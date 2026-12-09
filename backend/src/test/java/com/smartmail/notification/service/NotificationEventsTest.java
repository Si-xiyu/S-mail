package com.smartmail.notification.service;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static com.smartmail.notification.service.NotificationEvents.State.HANDLED;
import static com.smartmail.notification.service.NotificationEvents.State.READ;
import static com.smartmail.notification.service.NotificationEvents.State.UNREAD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationEventsTest {
    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private NotificationEvents events;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        jdbc = new JdbcTemplate(database);
        jdbc.execute("SET MODE MySQL");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(database);
        new NotificationSchema(database);
        events = new NotificationEvents(jdbc);

        jdbc.update("""
                INSERT INTO sys_user (id, email, username, password_hash)
                VALUES (1, 'first@example.com', 'first', 'hash1'), (2, 'second@example.com', 'second', 'hash2')
                """);
        jdbc.update("""
                INSERT INTO mail_account (id, user_id, provider, email, sync_error, last_attempt_at)
                VALUES (10, 1, 'QQ', 'first@qq.com', 'provider-secret', '2026-12-09 14:15:00'),
                       (20, 2, 'QQ', 'second@qq.com', 'other-user-error', '2026-12-09 14:15:00'),
                       (30, 1, 'QQ', 'healthy@qq.com', NULL, '2026-12-09 14:15:00')
                """);
        UserContext.set(new CurrentUser(1L, "first@example.com", "first"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
        database.shutdown();
    }

    @Test
    void keepsSyncStateForRetriesOnTheSameDayAndStartsFreshOnTheNextDay() {
        var first = events.list("connection-failure", 0, 20);
        assertThat(first.records()).singleElement().satisfies(event -> {
            assertThat(event.accountEmail()).isEqualTo("first@qq.com");
            assertThat(event.state()).isEqualTo(UNREAD);
            assertThat(event.toString()).doesNotContain("provider-secret");
        });
        String id = first.records().get(0).id();
        assertThat(events.mark(id, READ).state()).isEqualTo(READ);
        jdbc.update("UPDATE mail_account SET last_attempt_at = '2026-12-09 15:15:00' WHERE id = 10");
        assertThat(events.list("connection-failure", 0, 20).records()).singleElement().satisfies(event -> {
            assertThat(event.id()).isEqualTo(id);
            assertThat(event.state()).isEqualTo(READ);
        });
        jdbc.update("UPDATE mail_account SET last_attempt_at = '2026-12-10 00:15:00' WHERE id = 10");
        assertThat(events.list("connection-failure", 0, 20).records()).singleElement().satisfies(event -> {
            assertThat(event.id()).isNotEqualTo(id);
            assertThat(event.state()).isEqualTo(UNREAD);
        });
    }

    @Test
    void groupsDenialsByOwnedKeyAndActionAndPersistsMonotonicState() {
        audit(1, 61L, "READ_LIST", "DENY", "2026-12-09 10:00:00");
        audit(1, 61L, "READ_LIST", "DENY", "2026-12-09 11:00:00");
        audit(1, 61L, "READ_DETAIL", "DENY", "2026-12-09 12:00:00");
        audit(1, 62L, "READ_LIST", "DENY", "2026-12-09 13:00:00");
        audit(1, 62L, "secret-in-action", "DENY", "2026-12-09 14:00:00");
        audit(1, 63L, "AUTHENTICATE", "DENY", "2026-12-09 09:30:00");
        audit(1, 61L, "READ_ATTACHMENT", "ALLOW", "2026-12-09 15:00:00");
        audit(2, 71L, "READ_LIST", "DENY", "2026-12-09 15:00:00");
        audit(1, null, "KEY_VERIFY", "DENY", "2026-12-09 16:00:00");

        var first = events.list("security-access", 0, 20);
        assertThat(first.total()).isEqualTo(5);
        assertThat(first.records()).extracting(NotificationEvents.Event::action)
                .containsExactly("OTHER", "READ_LIST", "READ_DETAIL", "READ_LIST", "AUTHENTICATE");
        assertThat(first.records().toString()).doesNotContain("secret");
        var latestReadList = first.records().get(3);
        assertThat(latestReadList.occurredAt()).startsWith("2026-12-09T11:00:00");

        assertThat(events.mark(latestReadList.id(), HANDLED).state()).isEqualTo(HANDLED);
        assertThat(events.mark(latestReadList.id(), READ).state()).isEqualTo(HANDLED);
        audit(1, 61L, "READ_LIST", "DENY", "2026-12-10 11:00:00");
        NotificationEvents reloaded = new NotificationEvents(new JdbcTemplate(database));
        var page = reloaded.list("all", 0, 1);
        assertThat(page.total()).isEqualTo(6);
        assertThat(page.records()).singleElement().satisfies(event -> {
            assertThat(event.id()).isEqualTo(latestReadList.id());
            assertThat(event.state()).isEqualTo(HANDLED);
        });

        UserContext.set(new CurrentUser(2L, "second@example.com", "second"));
        assertThat(reloaded.list("all", 0, 20).total()).isEqualTo(2);
        assertThatThrownBy(() -> reloaded.mark(latestReadList.id(), READ))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(404));
        assertThatThrownBy(() -> reloaded.mark("sync:10:2026-12-09", READ))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(404));
    }

    private void audit(int user, Long key, String action, String decision, String at) {
        jdbc.update("""
                INSERT INTO agent_access_audit (user_id, key_id, action, decision, created_at,
                                                principal, reason, resource, user_agent)
                VALUES (?, ?, ?, ?, CAST(? AS TIMESTAMP), 'secret-principal', 'secret-reason',
                        'secret-resource', 'secret-agent')
                """, user, key, action, decision, at);
    }
}
