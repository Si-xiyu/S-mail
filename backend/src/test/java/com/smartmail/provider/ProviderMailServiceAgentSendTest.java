package com.smartmail.provider;

import com.smartmail.attachment.entity.PendingAttachment;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.dto.MailSendResponse;
import com.smartmail.mail.dto.SendMailRequest;
import jakarta.mail.BodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 只带 Agent Key、没有 Web 会话时也必须能走完现有 Provider 发信路径。
 * 这里使用真实 ProviderMailService 与附件绑定，只 mock 上游 Gmail API。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:provider-agent-send;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-provider-agent-send",
        "smartmail.provider-sync-delay-ms=3600000"
})
class ProviderMailServiceAgentSendTest {

    @Autowired ProviderMailService providerMail;
    @Autowired AttachmentService attachmentService;
    @Autowired ApiKeyCryptoService crypto;
    @Autowired JdbcTemplate jdbc;
    @MockBean GmailProvider gmail;
    @MockBean ImapSmtpProvider imap;

    private long accountId;

    @BeforeEach
    void setUp() throws Exception {
        UserContext.clear();
        jdbc.update("DELETE FROM mail_attachment");
        jdbc.update("DELETE FROM pending_attachment");
        jdbc.update("DELETE FROM mail_provider_message");
        jdbc.update("DELETE FROM mailbox_item");
        jdbc.update("DELETE FROM mail_recipient");
        jdbc.update("DELETE FROM mail_message");
        jdbc.update("DELETE FROM mail_account");
        jdbc.update("INSERT INTO mail_account(user_id, provider, email, credential) VALUES(1, 'GMAIL', ?, ?)",
                "agent@example.net", crypto.encryptExact("test-refresh"));
        accountId = jdbc.queryForObject("SELECT id FROM mail_account WHERE email='agent@example.net'", Long.class);
        reset(gmail, imap);
        when(gmail.type()).thenReturn("GMAIL");
        when(gmail.send(any(), any(MimeMessage.class), isNull()))
                .thenReturn(new MailProvider.Submission("sent-1", "thread-1"));
    }

    @Test
    void keyOnlySendBindsAttachmentsWithoutWebSession() throws Exception {
        PendingAttachment pending = attachmentService.storeForUser(1L, "note.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));

        MailSendResponse response = providerMail.sendForUser(1L, accountId, request(List.of(pending.getId())));

        assertThat(response).isNotNull();
        assertThat(response.mailId()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_attachment WHERE mail_id=?",
                Long.class, response.mailId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM pending_attachment WHERE id=?",
                String.class, pending.getId())).isEqualTo("BOUND");
        verify(gmail).send(any(), any(MimeMessage.class), isNull());
    }

    @Test
    void usesStoredSnapshotMimeForAttachmentHeader() throws Exception {
        PendingAttachment pending = attachmentService.storeForUser(1L, "note.txt", "application/pdf",
                "hello".getBytes(StandardCharsets.UTF_8));

        providerMail.sendForUser(1L, accountId, request(List.of(pending.getId())));

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(gmail).send(any(), captor.capture(), isNull());
        MimeMultipart multipart = (MimeMultipart) captor.getValue().getContent();
        boolean found = false;
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            if ("note.txt".equals(part.getFileName())) {
                found = true;
                String[] contentType = part.getHeader("Content-Type");
                assertThat(contentType).isNotNull();
                assertThat(contentType[0]).contains("application/pdf");
            }
        }
        assertThat(found).isTrue();
    }

    @Test
    void keyOnlySendWithoutAttachmentAlsoSkipsWebUserLookup() throws Exception {
        MailSendResponse response = providerMail.sendForUser(1L, accountId, request(List.of()));
        assertThat(response).isNotNull();
        verify(gmail).send(any(), any(MimeMessage.class), isNull());
    }

    private SendMailRequest request(List<Long> attachments) {
        return new SendMailRequest(List.of("alice@example.com"), null, null,
                "Agent 发信", "正文", null, attachments, null, accountId);
    }
}
