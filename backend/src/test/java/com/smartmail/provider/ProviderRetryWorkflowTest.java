package com.smartmail.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.UIDFolder;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end retry path: uses the real ImapSmtpProvider/ProviderMailService and
 * only fakes the Jakarta Mail connection. A body read failure must leave a
 * retryable placeholder that a later sync completes even though the cursor
 * advanced.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:provider-retry;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-provider-retry",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class ProviderRetryWorkflowTest {
    private static final byte[] RAW = """
            From: author@example.net
            To: retry@qq.com
            Subject: Retried body
            Message-ID: <retry@example.net>
            MIME-Version: 1.0
            Content-Type: text/plain; charset=UTF-8

            Retried body.
            """.getBytes(StandardCharsets.UTF_8);

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockBean GmailProvider gmail;
    @MockBean ImapSmtpConnectionFactory connections;

    @BeforeEach
    void setUp() {
        when(gmail.type()).thenReturn("GMAIL");
    }

    @Test
    void bodyFailureIsRetriedAgainstTheRealProviderAfterTheCursorAdvanced() throws Exception {
        Store store = mock(Store.class);
        Folder folder = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
        Folder root = mock(Folder.class);
        IMAPMessage message = mock(IMAPMessage.class);
        UIDFolder uids = (UIDFolder) folder;
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(store.getDefaultFolder()).thenReturn(root);
        when(root.list("*")).thenReturn(new Folder[0]);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getType()).thenReturn(Folder.HOLDS_MESSAGES);
        when(folder.getMessageCount()).thenReturn(1);
        when(folder.getUnreadMessageCount()).thenReturn(0);
        when(folder.getMessages(1, 1)).thenReturn(new Message[]{message});
        when(uids.getUIDValidity()).thenReturn(100L);
        when(uids.getUIDNext()).thenReturn(12L);
        when(uids.getUID(message)).thenReturn(11L);
        when(uids.getMessagesByUID(anyLong(), anyLong())).thenReturn(new Message[0]);
        when(uids.getMessagesByUID(any(long[].class))).thenReturn(new Message[]{message});
        when(message.getMessageNumber()).thenReturn(1);
        when(message.isExpunged()).thenReturn(false);
        when(message.isSet(any(Flags.Flag.class))).thenReturn(false);
        when(message.getReceivedDate()).thenReturn(Date.from(Instant.parse("2026-12-07T08:00:00Z")));
        when(message.getSize()).thenReturn(RAW.length);
        when(message.getMimeStream())
                .thenThrow(new MessagingException("transient body failure"))
                .thenReturn(new ByteArrayInputStream(RAW));
        Transport transport = mock(Transport.class);
        when(transport.isConnected()).thenReturn(true);
        when(connections.connectImap(any(), any(), any())).thenReturn(store);
        when(connections.connectSmtp(any(), any(), any())).thenReturn(transport);

        String owner = login("demo@smartmail.local");
        var response = http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"QQ\",\"email\":\"retry@qq.com\",\"secret\":\"auth-code\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        long account = json.readTree(response.getContentAsString()).path("data").path("id").asLong();

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        long mail = jdbc.queryForObject(
                "SELECT mail_id FROM mail_provider_message WHERE account_id=? AND needs_body=TRUE",
                Long.class, account);
        assertThat(jdbc.queryForObject("SELECT subject FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("(正文过大或邮件格式无法读取)");

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));

        assertThat(jdbc.queryForObject("SELECT subject FROM mail_message WHERE id=?", String.class, mail))
                .isEqualTo("Retried body");
        assertThat(jdbc.queryForObject("SELECT content_text FROM mail_message WHERE id=?", String.class, mail))
                .contains("Retried body.");
        assertThat(jdbc.queryForObject(
                "SELECT needs_body FROM mail_provider_message WHERE account_id=? AND remote_key LIKE 'INBOX/%'",
                Boolean.class, account)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=?", Integer.class, account))
                .isEqualTo(1);
    }

    private String login(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("data").path("token").asText();
    }
}
