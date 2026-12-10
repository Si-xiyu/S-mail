package com.smartmail.mailbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the Agent Mail "All" aggregate against real SQL (H2 in MySQL mode):
 * one scoped statement has to produce both the page and its exact total across
 * several native addresses, with stable ordering and an empty-page total.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-inbox-aggregate;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class AgentInboxApiTest {

    private static final String PATH = "/api/v1/mailbox/agent-inbox";
    private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 9, 10, 0);

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private long userId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mailbox_item WHERE account_id IS NOT NULL");
        jdbc.update("DELETE FROM mail_provider_message");
        jdbc.update("DELETE FROM native_mailbox");
        jdbc.update("DELETE FROM mail_account");
        jdbc.update("DELETE FROM mail_message WHERE message_no LIKE 'AGENT-INBOX-%'");
        userId = jdbc.queryForObject("SELECT id FROM sys_user WHERE email='demo@smartmail.local'", Long.class);
    }

    @Test
    void pagesMultipleNativeInboxesFromOneAggregateWithExactTotal() throws Exception {
        long alpha = nativeAccount("alpha", "ACTIVE");
        long beta = nativeAccount("beta", "ACTIVE");
        long gamma = nativeAccount("gamma", "ACTIVE");
        long[] accounts = {alpha, beta, gamma};
        String[] emails = {
                "agent-inbox-alpha@smail.local",
                "agent-inbox-beta@smail.local",
                "agent-inbox-gamma@smail.local"
        };

        List<Long> inserted = new ArrayList<>();
        List<String> insertedEmails = new ArrayList<>();
        // Interleave the three addresses so no single-address window can satisfy a page.
        for (int minute = 0; minute < 45; minute++) {
            int target = minute % accounts.length;
            inserted.add(item(userId, accounts[target], emails[target], "INBOX", false, BASE.plusMinutes(minute)));
            insertedEmails.add(emails[target]);
        }

        JsonNode firstPage = all(1, 20);
        assertThat(firstPage.path("total").asLong()).isEqualTo(45);
        assertThat(firstPage.path("page").asLong()).isEqualTo(1);
        assertThat(firstPage.path("pageSize").asLong()).isEqualTo(20);
        assertThat(itemIds(firstPage)).containsExactlyElementsOf(reversedRange(inserted, 44, 25));
        assertThat(accountEmails(firstPage)).containsExactlyElementsOf(reversedEmails(insertedEmails, 44, 25));

        JsonNode secondPage = all(2, 20);
        assertThat(secondPage.path("total").asLong()).isEqualTo(45);
        assertThat(itemIds(secondPage)).containsExactlyElementsOf(reversedRange(inserted, 24, 5));

        JsonNode thirdPage = all(3, 20);
        assertThat(thirdPage.path("total").asLong()).isEqualTo(45);
        assertThat(itemIds(thirdPage)).containsExactlyElementsOf(reversedRange(inserted, 4, 0));

        Set<Long> seen = new HashSet<>();
        for (JsonNode page : List.of(firstPage, secondPage, thirdPage)) {
            seen.addAll(itemIds(page));
        }
        assertThat(seen).hasSize(45);
        assertThat(seen).containsExactlyInAnyOrderElementsOf(inserted);
    }

    @Test
    void breaksReceivedAtTiesByItemIdDescending() throws Exception {
        long account = nativeAccount("tie", "ACTIVE");
        long first = item(userId, account, "agent-tie@smail.local", "INBOX", false, BASE);
        long second = item(userId, account, "agent-tie@smail.local", "INBOX", false, BASE);

        JsonNode page = all(1, 20);

        assertThat(page.path("total").asLong()).isEqualTo(2);
        assertThat(itemIds(page)).containsExactly(second, first);
    }

    @Test
    void returnsTheAccurateTotalWhenTheRequestedPageIsEmpty() throws Exception {
        long account = nativeAccount("empty-page", "ACTIVE");
        item(userId, account, "agent-empty@smail.local", "INBOX", false, BASE);
        item(userId, account, "agent-empty@smail.local", "INBOX", false, BASE.plusMinutes(1));
        item(userId, account, "agent-empty@smail.local", "INBOX", false, BASE.plusMinutes(2));

        JsonNode page = all(7, 20);

        assertThat(page.path("records")).isEmpty();
        assertThat(page.path("total").asLong()).isEqualTo(3);
        assertThat(page.path("page").asLong()).isEqualTo(7);
    }

    @Test
    void scopesToTheCurrentUsersActiveNativeInboxes() throws Exception {
        long active = nativeAccount("scope-active", "ACTIVE");
        long pending = nativeAccount("scope-pending", "PENDING");
        long deleting = nativeAccount("scope-deleting", "DELETING");
        long deleted = nativeAccount("scope-deleted", "DELETED");
        long gmail = account(userId, "GMAIL", "scope-gmail@example.com");

        long visible = item(userId, active, "agent-scope@smail.local", "INBOX", false, BASE.plusMinutes(3));
        long lowercase = item(userId, active, "agent-scope@smail.local", "inbox", false, BASE.plusMinutes(2));
        item(userId, active, "agent-scope@smail.local", "INBOX", true, BASE.plusMinutes(1));
        item(userId, active, "agent-scope@smail.local", "SENT", false, BASE);
        item(userId, pending, "agent-scope@smail.local", "INBOX", false, BASE);
        item(userId, deleting, "agent-scope@smail.local", "INBOX", false, BASE);
        item(userId, deleted, "agent-scope@smail.local", "INBOX", false, BASE);
        item(userId, gmail, "scope-gmail@example.com", "INBOX", false, BASE);

        String otherEmail = "agent-inbox-other-" + UUID.randomUUID() + "@smartmail.local";
        String passwordHash = jdbc.queryForObject(
                "SELECT password_hash FROM sys_user WHERE email='demo@smartmail.local'", String.class);
        jdbc.update("INSERT INTO sys_user(email, username, password_hash, status) VALUES(?, 'Other', ?, 'ACTIVE')",
                otherEmail, passwordHash);
        long otherUser = jdbc.queryForObject("SELECT id FROM sys_user WHERE email=?", Long.class, otherEmail);
        long otherNative = nativeAccount(otherUser, "foreign", "ACTIVE");
        item(otherUser, otherNative, "agent-foreign@smail.local", "INBOX", false, BASE);

        JsonNode page = all(1, 20);

        assertThat(page.path("total").asLong()).isEqualTo(2);
        assertThat(itemIds(page)).containsExactly(visible, lowercase);
        assertThat(accountEmails(page)).containsOnly("agent-inbox-scope-active@smail.local");
    }

    @Test
    void filtersTheAggregateToOneNativeAddress() throws Exception {
        long alpha = nativeAccount("filter-alpha", "ACTIVE");
        long beta = nativeAccount("filter-beta", "ACTIVE");
        long gmail = account(userId, "GMAIL", "filter-gmail@example.com");
        item(userId, alpha, "agent-filter-a@smail.local", "INBOX", false, BASE.plusMinutes(2));
        item(userId, alpha, "agent-filter-a@smail.local", "INBOX", false, BASE.plusMinutes(1));
        item(userId, beta, "agent-filter-b@smail.local", "INBOX", false, BASE);
        item(userId, gmail, "filter-gmail@example.com", "INBOX", false, BASE);

        JsonNode onlyAlpha = all(1, 20, alpha);
        assertThat(onlyAlpha.path("total").asLong()).isEqualTo(2);
        assertThat(accountEmails(onlyAlpha)).containsOnly("agent-inbox-filter-alpha@smail.local");

        JsonNode onlyBeta = all(1, 20, beta);
        assertThat(onlyBeta.path("total").asLong()).isEqualTo(1);
        assertThat(accountEmails(onlyBeta)).containsOnly("agent-inbox-filter-beta@smail.local");

        assertThat(all(1, 20, gmail).path("total").asLong()).isZero();
        assertThat(all(1, 20, 999_999L).path("total").asLong()).isZero();

        String otherEmail = "agent-inbox-filter-other-" + UUID.randomUUID() + "@smartmail.local";
        String passwordHash = jdbc.queryForObject(
                "SELECT password_hash FROM sys_user WHERE email='demo@smartmail.local'", String.class);
        jdbc.update("INSERT INTO sys_user(email, username, password_hash, status) VALUES(?, 'Other', ?, 'ACTIVE')",
                otherEmail, passwordHash);
        long otherUser = jdbc.queryForObject("SELECT id FROM sys_user WHERE email=?", Long.class, otherEmail);
        long otherNative = nativeAccount(otherUser, "filter-other", "ACTIVE");
        item(otherUser, otherNative, "agent-inbox-filter-other@smail.local", "INBOX", false, BASE);
        assertThat(all(1, 20, otherNative).path("total").asLong()).isZero();
    }

    @Test
    void normalizesPageAndCapsPageSize() throws Exception {
        long account = nativeAccount("clamp", "ACTIVE");
        for (int index = 0; index < 3; index++) {
            item(userId, account, "agent-clamp@smail.local", "INBOX", false, BASE.plusMinutes(index));
        }

        JsonNode minimums = all(0, 0);
        assertThat(minimums.path("page").asLong()).isEqualTo(1);
        assertThat(minimums.path("pageSize").asLong()).isEqualTo(1);
        assertThat(itemIds(minimums)).hasSize(1);
        assertThat(minimums.path("total").asLong()).isEqualTo(3);

        JsonNode maximums = all(1, 500);
        assertThat(maximums.path("pageSize").asLong()).isEqualTo(50);
        assertThat(itemIds(maximums)).hasSize(3);
    }

    @Test
    void rejectsAnonymousAggregateRequest() throws Exception {
        http.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    private JsonNode all(long page, long pageSize) throws Exception {
        return all(page, pageSize, null);
    }

    private JsonNode all(long page, long pageSize, Long accountId) throws Exception {
        var request = get(PATH)
                .param("page", String.valueOf(page))
                .param("pageSize", String.valueOf(pageSize));
        if (accountId != null) {
            request.param("accountId", String.valueOf(accountId));
        }
        var response = http.perform(request.header("Authorization", authorization("demo@smartmail.local")))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private long account(long owner, String provider, String email) {
        jdbc.update("INSERT INTO mail_account(user_id, provider, email) VALUES(?, ?, ?)", owner, provider, email);
        return jdbc.queryForObject(
                "SELECT id FROM mail_account WHERE user_id=? AND provider=? AND email=?",
                Long.class, owner, provider, email);
    }

    private long nativeAccount(String localPart, String status) {
        String address = "agent-inbox-" + localPart + "@smail.local";
        long accountId = account(userId, "NATIVE", address);
        jdbc.update("INSERT INTO native_mailbox(id, user_id, address, local_part, display_name, status, " +
                        "active_address) VALUES(?, ?, ?, ?, ?, ?, ?)",
                accountId, userId, address, localPart, localPart, status,
                "ACTIVE".equals(status) ? address : null);
        return accountId;
    }

    private long nativeAccount(long owner, String localPart, String status) {
        String address = "agent-inbox-" + localPart + "@smail.local";
        jdbc.update("INSERT INTO mail_account(user_id, provider, email) VALUES(?, 'NATIVE', ?)", owner, address);
        long accountId = jdbc.queryForObject(
                "SELECT id FROM mail_account WHERE user_id=? AND email=?", Long.class, owner, address);
        jdbc.update("INSERT INTO native_mailbox(id, user_id, address, local_part, display_name, status, " +
                        "active_address) VALUES(?, ?, ?, ?, ?, ?, ?)",
                accountId, owner, address, localPart, localPart, status,
                "ACTIVE".equals(status) ? address : null);
        return accountId;
    }

    private long item(long owner, long accountId, String accountEmail, String folder, boolean deleted,
                      LocalDateTime receivedAt) {
        String messageNo = "AGENT-INBOX-" + UUID.randomUUID();
        jdbc.update("INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text, " +
                        "has_attachment) VALUES(?, 0, 'sender@example.net', ?, 'Body', FALSE)",
                messageNo, folder + " message");
        long mailId = jdbc.queryForObject(
                "SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
        jdbc.update("INSERT INTO mailbox_item(user_id, mail_id, account_id, account_email, folder, " +
                        "read_flag, star_flag, deleted_flag, priority, received_at) " +
                        "VALUES(?, ?, ?, ?, ?, FALSE, FALSE, ?, 'NORMAL', ?)",
                owner, mailId, accountId, accountEmail, folder, deleted, Timestamp.valueOf(receivedAt));
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=?", Long.class, mailId);
    }

    private String authorization(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email,
                                "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();
    }

    private static List<Long> itemIds(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode record : page.path("records")) {
            ids.add(record.path("itemId").asLong());
        }
        return ids;
    }

    private static List<String> accountEmails(JsonNode page) {
        List<String> emails = new ArrayList<>();
        for (JsonNode record : page.path("records")) {
            emails.add(record.path("accountEmail").asText());
        }
        return emails;
    }

    private static List<Long> reversedRange(List<Long> values, int from, int to) {
        List<Long> result = new ArrayList<>();
        for (int index = from; index >= to; index--) {
            result.add(values.get(index));
        }
        return result;
    }

    private static List<String> reversedEmails(List<String> values, int from, int to) {
        List<String> result = new ArrayList<>();
        for (int index = from; index >= to; index--) {
            result.add(values.get(index));
        }
        return result;
    }
}
