package com.smartmail.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.mail.dto.SendMailRequest;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:provider-workflow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-provider-workflow",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ProviderWorkflowTest {
    private static final String GMAIL_AUTHORIZE = "/api/v1/mail-accounts/gmail/authorize";
    private static final String GMAIL_CALLBACK = "/api/v1/mail-accounts/gmail/callback";
    private static final String RAW = """
            From: author@example.net
            To: remote@gmail.com
            Subject: Provider test
            Message-ID: <first@example.net>
            Reply-To: service@example.net
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="test"

            --test
            Content-Type: text/plain; charset=UTF-8

            Provider body.
            --test
            Content-Type: text/plain; name="test.txt"
            Content-Disposition: attachment; filename="test.txt"

            Provider attachment.
            --test--
            """;

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockBean GmailProvider gmail;
    @MockBean ImapSmtpProvider imap;

    @Test
    void oauthImportAndReplyPreserveAccountOwnershipAndAvoidDuplicateSent() throws Exception {
        String owner = login("demo@smartmail.local");
        String unrelated = login("teacher@smartmail.local");
        when(gmail.type()).thenReturn("GMAIL");
        when(gmail.authorization(anyString(), anyString())).thenAnswer(call -> "https://example.test/auth?state=" + call.getArgument(0));
        when(gmail.exchange(eq("google-code"), anyString())).thenReturn(new GmailProvider.Connection("remote@gmail.com", "test-refresh"));
        var start = http.perform(post("/api/v1/mail-accounts/gmail/authorize").header("Authorization", owner))
                .andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) start.getRequest().getSession(false);
        String state = json.readTree(start.getResponse().getContentAsString()).path("data").path("url")
                .asText().split("=", 2)[1];
        http.perform(get("/api/v1/mail-accounts/gmail/callback").session(session)
                        .param("state", "other").param("code", "google-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=failed"));
        http.perform(get("/api/v1/mail-accounts/gmail/callback").session(session)
                        .param("state", state).param("code", "google-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=connected"));
        http.perform(get("/api/v1/mail-accounts/gmail/callback").session(session)
                        .param("state", state).param("code", "google-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=failed"));

        long account = jdbc.queryForObject("SELECT id FROM mail_account WHERE email='remote@gmail.com'", Long.class);
        assertThat(jdbc.queryForObject("SELECT credential FROM mail_account WHERE id=?", String.class, account))
                .startsWith("enc:v1:").doesNotContain("test-refresh");
        http.perform(get("/api/v1/mail-accounts").header("Authorization", unrelated))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", unrelated))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/mail-accounts").header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.email=='remote@gmail.com')].email")
                        .value(org.hamcrest.Matchers.hasItem("remote@gmail.com")))
                .andExpect(jsonPath("$.data[0].credential").doesNotExist());

        var received = new MailProvider.Change("incoming", "thread", "INBOX", false, false,
                Instant.now(), RAW.getBytes(StandardCharsets.UTF_8), false);
        when(gmail.sync(argThat(a -> a.cursor() == null), eq(Set.of()), eq(Set.of())))
                .thenReturn(new MailProvider.Batch("1", List.of(received)));
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        long mail = jdbc.queryForObject("SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key='incoming'",
                Long.class, account);
        long attachment = jdbc.queryForObject("SELECT id FROM mail_attachment WHERE mail_id=?", Long.class, mail);
        http.perform(get("/api/v1/mails/" + mail).header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.subject").value("Provider test"))
                .andExpect(jsonPath("$.data.contentText").value("Provider body."))
                .andExpect(jsonPath("$.data.replyTo").value("service@example.net"));
        http.perform(get("/api/v1/attachments/" + attachment + "/download").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(content().string("Provider attachment."));
        http.perform(get("/api/v1/attachments/" + attachment + "/download").header("Authorization", unrelated))
                .andExpect(status().isForbidden());

        var flags = http.perform(patch("/api/v1/mailbox/items/" +
                                jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=?", Long.class, mail) + "/read")
                        .header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"read\":true}"));
        flags.andExpect(status().isOk());
        verify(gmail).updateFlags(any(), eq("incoming"), eq(true), isNull());

        when(gmail.send(any(), any(MimeMessage.class), eq("thread"))).thenAnswer(call -> {
            MimeMessage message = call.getArgument(1);
            assertThat(message.getHeader("In-Reply-To", null)).isEqualTo("<first@example.net>");
            return new MailProvider.Submission("sent", "thread");
        });
        var request = new SendMailRequest(List.of("author@example.net"), null, null,
                "Re: Provider test", "reply", null, null, mail);
        http.perform(post("/api/v1/mails").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.delivery.submitted[0]").value("author@example.net"))
                .andExpect(jsonPath("$.data.delivery.delivered").isEmpty());
        long sent = jdbc.queryForObject("SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key='sent'",
                Long.class, account);

        var sentUpdate = new MailProvider.Change("sent", "thread", "SENT", true, false, Instant.now(), null, false);
        doReturn(new MailProvider.Batch("2", List.of(sentUpdate, received)))
                .when(gmail).sync(any(), eq(Set.of("incoming", "sent")), eq(Set.of()));
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=? AND folder='SENT'",
                Long.class, account)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT parent_mail_id FROM mail_message WHERE id=?", Long.class, sent)).isEqualTo(mail);

        http.perform(delete("/api/v1/mail-accounts/" + account).header("Authorization", owner))
                .andExpect(status().isOk());
        verify(gmail).revoke("test-refresh");
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isBadRequest());
        http.perform(get("/api/v1/mails/" + mail).header("Authorization", owner)).andExpect(status().isOk());

        long cachedItemId = jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=?", Long.class, mail);
        http.perform(patch("/api/v1/mailbox/items/" + cachedItemId + "/read")
                        .header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"read\":false}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT read_flag FROM mailbox_item WHERE id=?", Boolean.class, cachedItemId))
                .isFalse();
        verify(gmail, times(1)).updateFlags(any(), anyString(), any(), any());
    }

    @Test
    void cancelledAndFailedGoogleCallbacksAllowFreshAuthorizationWithoutExposingDetails(CapturedOutput output)
            throws Exception {
        String owner = login("demo@smartmail.local");
        when(gmail.authorization(anyString(), anyString())).thenAnswer(call -> "https://example.test/auth?state=" + call.getArgument(0));
        var start = http.perform(post(GMAIL_AUTHORIZE).header("Authorization", owner))
                .andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) start.getRequest().getSession(false);
        var cancelled = (AccountController.OAuthAttempt) session.getAttribute("gmail-oauth");

        http.perform(get(GMAIL_CALLBACK).session(session).param("state", cancelled.state())
                        .param("error", "access_denied").param("error_description", "fixture-private-description")
                        .param("code", "fixture-unexpected-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=failed"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(""));
        assertThat(session.getAttribute("gmail-oauth")).isNull();
        verify(gmail, never()).exchange(anyString(), anyString());

        http.perform(post(GMAIL_AUTHORIZE).session(session).header("Authorization", owner)).andExpect(status().isOk());
        var retry = (AccountController.OAuthAttempt) session.getAttribute("gmail-oauth");
        assertThat(retry.state()).isNotEqualTo(cancelled.state());
        assertThat(retry.verifier()).isNotEqualTo(cancelled.verifier());
        when(gmail.exchange("fixture-authorization-code", retry.verifier()))
                .thenThrow(new IllegalStateException("fixture-private-token-response"));
        http.perform(get(GMAIL_CALLBACK).session(session).param("state", retry.state())
                        .param("code", "fixture-authorization-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=failed"))
                .andExpect(content().string(""));
        assertThat(session.getAttribute("gmail-oauth")).isNull();
        assertThat(retry.toString()).doesNotContain(retry.token(), retry.verifier(), retry.state());
        assertThat(output.getAll()).contains("Gmail OAuth callback failed (IllegalStateException)")
                .doesNotContain("fixture-private-token-response", "fixture-private-description",
                        "fixture-authorization-code", "fixture-unexpected-code", retry.token(), retry.verifier());
    }

    @Test
    void callbackWithoutSessionReturnsToWorkbenchWithoutExchangingCode() throws Exception {
        http.perform(get(GMAIL_CALLBACK).param("state", "fixture-state").param("code", "fixture-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=failed"));
        verify(gmail, never()).exchange(anyString(), anyString());
    }

    @Test
    void expiredAttemptReturnsToWorkbenchWithoutExchangingCode() throws Exception {
        var session = new MockHttpSession();
        session.setAttribute("gmail-oauth", new AccountController.OAuthAttempt(
                1, "fixture-token", "fixture-state", "fixture-verifier", System.currentTimeMillis() - 601_000));

        http.perform(get(GMAIL_CALLBACK).session(session).param("state", "fixture-state").param("code", "fixture-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/mail?gmail=failed"));
        verify(gmail, never()).exchange(anyString(), anyString());
    }

    private String login(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(java.util.Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("data").path("token").asText();
    }
}
