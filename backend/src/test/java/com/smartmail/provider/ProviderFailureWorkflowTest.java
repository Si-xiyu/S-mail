package com.smartmail.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression flow for the cases called out by A01: repeated sync is
 * idempotent, and a message whose body cannot be parsed is still cached as a
 * visible placeholder instead of being silently dropped.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:provider-failure;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-provider-failure",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class ProviderFailureWorkflowTest {
    private static final byte[] RECOVERED_MIME = """
            From: author@example.net
            To: first@qq.com
            Subject: Recovered body
            Message-ID: <recovered@example.net>
            MIME-Version: 1.0
            Content-Type: text/plain; charset=UTF-8

            Recovered body.
            """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockBean GmailProvider gmail;
    @MockBean ImapSmtpProvider imap;

    @BeforeEach
    void setUp() {
        when(gmail.type()).thenReturn("GMAIL");
        when(imap.type()).thenReturn("QQ");
        when(imap.resolve(any())).thenReturn(new ImapSmtpSettings(
                "QQ", "imap.qq.com", 993, "SSL", "smtp.qq.com", 465, "SSL"));
        when(imap.test(any(), any(), any())).thenReturn(new ProviderConnectionTest(
                true, true, "IMAP 连接成功", true, "SMTP 连接成功",
                "QQ", "imap.qq.com", 993, "SSL", "smtp.qq.com", 465, "SSL", List.of()));
    }

    @Test
    void malformedMimeIsCachedAsPlaceholderThenHydratedOnRetry() throws Exception {
        String owner = login("demo@smartmail.local");
        long account = bindQq(owner);

        var broken = new MailProvider.Change("broken-uid", "thread", "INBOX", false, false,
                Instant.now(), MimeContentTest.INVALID_HEADER_MESSAGE, false);
        var recovered = new MailProvider.Change("broken-uid", "thread", "INBOX", false, false,
                Instant.now(), RECOVERED_MIME, false);
        when(imap.sync(any(), any(), any())).thenReturn(
                new MailProvider.Batch("cursor-1", List.of(broken)),
                new MailProvider.Batch("cursor-2", List.of(recovered)),
                new MailProvider.Batch("cursor-2", List.of(recovered)));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));

        // A body that could not be parsed stays visible but has no durable link yet, so it is retried.
        long mail = jdbc.queryForObject(
                "SELECT mail_id FROM mailbox_item WHERE account_id=? AND folder='INBOX'", Long.class, account);
        assertThat(jdbc.queryForObject("SELECT subject FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("(正文过大或邮件格式无法读取)");
        assertThat(jdbc.queryForObject("SELECT sender_email FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("(未知发件人)");
        assertThat(jdbc.queryForObject("SELECT needs_body FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Boolean.class, account, "broken-uid")).isTrue();

        http.perform(get("/api/v1/mails/" + mail).header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subject").value("(正文过大或邮件格式无法读取)"));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT subject FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("Recovered body");
        assertThat(jdbc.queryForObject("SELECT content_text FROM mail_message WHERE id=?", String.class, mail))
                .contains("Recovered body.");
        assertThat(jdbc.queryForObject("SELECT needs_body FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Boolean.class, account, "broken-uid")).isFalse();

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=?", Integer.class, account))
                .isEqualTo(1);
    }

    @Test
    void transientBodyFailureKeepsTheMessageVisibleAndRetryable() throws Exception {
        String owner = login("teacher@smartmail.local");
        long account = bindQq(owner, "second@qq.com");

        var unreadable = new MailProvider.Change("unreadable-uid", null, "INBOX", false, false,
                Instant.now(), null, false, true);
        when(imap.sync(any(), any(), any())).thenReturn(new MailProvider.Batch("cursor-2", List.of(unreadable)));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=?",
                Integer.class, account)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT needs_body FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Boolean.class, account, "unreadable-uid")).isTrue();
    }

    @Test
    void removedRemoteMessageMarksTheCachedItemDeletedWithoutANullTimestampFailure() throws Exception {
        String owner = login("alice@smartmail.local");
        long account = bindQq(owner, "third@qq.com");
        var present = new MailProvider.Change("removed-uid", null, "INBOX", false, false,
                Instant.now(), RECOVERED_MIME, false);
        var removed = new MailProvider.Change("removed-uid", null, null, false, false, null, null, true);
        when(imap.sync(any(), any(), any())).thenReturn(
                new MailProvider.Batch("cursor-a", List.of(present)),
                new MailProvider.Batch("cursor-b", List.of(removed)));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        long item = jdbc.queryForObject("SELECT id FROM mailbox_item WHERE account_id=?", Long.class, account);

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT deleted_flag FROM mailbox_item WHERE id=?", Boolean.class, item))
                .isTrue();
    }

    private long bindQq(String owner) throws Exception {
        return bindQq(owner, "first@qq.com");
    }

    private long bindQq(String owner, String email) throws Exception {
        when(imap.test(any(), eq(email), any())).thenReturn(new ProviderConnectionTest(
                true, true, "IMAP 连接成功", true, "SMTP 连接成功",
                "QQ", "imap.qq.com", 993, "SSL", "smtp.qq.com", 465, "SSL", List.of()));
        var response = http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(AccountCredentials.legacy("QQ", email, "auth-code"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("data").path("id").asLong();
    }

    private String login(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("data").path("token").asText();
    }
}
