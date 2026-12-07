package com.smartmail.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.common.security.ApiKeyCryptoService;
import jakarta.mail.BodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 从 Key-only REST 进入真实 AgentSendService、ConnectedAgentMailboxGateway、
 * ProviderMailService 和附件绑定，只 mock 上游 Gmail API。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-provider-e2e;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-agent-provider-e2e",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=true",
        "smartmail.agent-keys.stub.keys[0].raw-key=smk_e2e",
        "smartmail.agent-keys.stub.keys[0].key-id=key_e2e",
        "smartmail.agent-keys.stub.keys[0].user-id=1",
        "smartmail.agent-keys.stub.keys[0].mailbox-id=101",
        "smartmail.agent-keys.stub.keys[0].mailbox-email=agent-e2e@example.net",
        "smartmail.agent-keys.stub.keys[0].send-policy=DIRECT"
})
@AutoConfigureMockMvc
class AgentSendProviderIntegrationTest {

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApiKeyCryptoService crypto;
    @MockBean GmailProvider gmail;
    @MockBean ImapSmtpProvider imap;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.update("DELETE FROM agent_send_attachment");
        jdbc.update("DELETE FROM agent_send_request");
        jdbc.update("DELETE FROM mail_provider_message");
        jdbc.update("DELETE FROM mail_attachment");
        jdbc.update("DELETE FROM pending_attachment");
        jdbc.update("DELETE FROM mailbox_item");
        jdbc.update("DELETE FROM mail_recipient");
        jdbc.update("DELETE FROM mail_message");
        jdbc.update("DELETE FROM mail_account");
        jdbc.update("INSERT INTO mail_account(id, user_id, provider, email, credential) VALUES(101, 1, 'GMAIL', ?, ?)",
                "agent-e2e@example.net", crypto.encryptExact("refresh"));
        reset(gmail, imap);
        when(gmail.type()).thenReturn("GMAIL");
        when(gmail.send(any(), any(MimeMessage.class), isNull()))
                .thenReturn(new MailProvider.Submission("remote-e2e", "thread-e2e"));
    }

    @Test
    void keyOnlyRestRequestReachesRealProviderPathWithBoundIdentityAndAttachment() throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("to", List.of("alice@example.com"));
        body.put("cc", List.of("bob@example.com"));
        body.put("subject", "端到端发信");
        body.put("contentText", "请查收附件。");
        body.put("attachments", List.of(Map.of(
                "name", "note.txt", "mimeType", "text/plain", "contentBase64", "aGVsbG8=")));

        var response = http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_e2e")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.mailboxEmail").value("agent-e2e@example.net"))
                .andReturn().getResponse();
        JsonNode data = json.readTree(response.getContentAsString()).path("data");
        assertThat(data.path("requestId").asText()).startsWith("asr_");

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(gmail).send(any(), captor.capture(), isNull());
        MimeMessage sent = captor.getValue();
        assertThat(sent.getFrom()[0].toString()).contains("agent-e2e@example.net");
        assertThat(sent.getAllRecipients()).extracting(Object::toString)
                .contains("alice@example.com", "bob@example.com");
        MimeMultipart multipart = (MimeMultipart) sent.getContent();
        boolean attachment = false;
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            if ("note.txt".equals(part.getFileName())) {
                attachment = true;
                assertThat(part.getContent().toString()).isEqualTo("hello");
            }
        }
        assertThat(attachment).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, data.path("requestId").asText())).isEqualTo("SUBMITTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_attachment", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT sender_email FROM mail_message", String.class))
                .isEqualTo("agent-e2e@example.net");
    }
}
