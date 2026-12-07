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
    void malformedMimeIsCachedAsPlaceholderAndRepeatedSyncIsIdempotent() throws Exception {
        String owner = login("demo@smartmail.local");
        long account = bindQq(owner);

        var broken = new MailProvider.Change("broken-uid", "thread", "INBOX", false, false,
                Instant.now(), MimeContentTest.INVALID_HEADER_MESSAGE, false);
        when(imap.sync(any(), any())).thenReturn(new MailProvider.Batch("cursor-1", List.of(broken)));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));

        long mail = jdbc.queryForObject(
                "SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key='broken-uid'",
                Long.class, account);
        assertThat(jdbc.queryForObject("SELECT subject FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("(正文过大或邮件格式无法读取)");
        assertThat(jdbc.queryForObject("SELECT sender_email FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("(未知发件人)");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=? AND mail_id=?",
                Integer.class, account, mail)).isEqualTo(1);

        http.perform(get("/api/v1/mails/" + mail).header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subject").value("(正文过大或邮件格式无法读取)"));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=?", Integer.class, account))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_provider_message WHERE account_id=?",
                Integer.class, account)).isEqualTo(1);
    }

    @Test
    void missingBodyStreamAlsoKeepsTheMessageVisible() throws Exception {
        String owner = login("teacher@smartmail.local");
        long account = bindQq(owner, "second@qq.com");

        var unreadable = new MailProvider.Change("unreadable-uid", null, "INBOX", false, false,
                Instant.now(), null, false);
        when(imap.sync(any(), any())).thenReturn(new MailProvider.Batch("cursor-2", List.of(unreadable)));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_provider_message WHERE account_id=?",
                Integer.class, account)).isEqualTo(1);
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
