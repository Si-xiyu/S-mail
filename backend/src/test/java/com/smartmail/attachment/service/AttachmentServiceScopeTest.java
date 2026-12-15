package com.smartmail.attachment.service;

import com.smartmail.attachment.config.AttachmentStorageConfig;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.attachment.mapper.PendingAttachmentMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttachmentServiceScopeTest {

    private MailAttachmentMapper attachmentMapper;
    private MailboxItemMapper mailboxMapper;
    private AttachmentService attachmentService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() throws Exception {
        attachmentMapper = mock(MailAttachmentMapper.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        AttachmentStorageConfig storage = new AttachmentStorageConfig(tempDir.toString(), 1024);
        attachmentService = new AttachmentService(
                storage,
                mock(PendingAttachmentMapper.class),
                attachmentMapper,
                mailboxMapper
        );
        UserContext.set(new CurrentUser(1L, "user@smartmail.local", "User"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void downloadRejectsAttachmentWhenMailboxScopeDoesNotContainTheMail() throws Exception {
        MailAttachment attachment = attachment(9L, 500L);
        when(attachmentMapper.selectById(9L)).thenReturn(attachment);
        when(mailboxMapper.findVisibleByUserAndMailAndAccount(1L, 500L, 11L)).thenReturn(null);

        assertThatThrownBy(() -> attachmentService.download(9L, 11L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void scopedDownloadRejectsDetachedUploadEvenForItsUploader() {
        MailAttachment attachment = attachment(9L, null);
        when(attachmentMapper.selectById(9L)).thenReturn(attachment);

        assertThatThrownBy(() -> attachmentService.download(9L, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void downloadAllowsAttachmentInsideRequestedMailbox() throws Exception {
        Path file = tempDir.resolve("report.txt");
        Files.writeString(file, "hello");
        MailAttachment attachment = attachment(9L, 500L);
        attachment.setStoragePath(file.toString());
        when(attachmentMapper.selectById(9L)).thenReturn(attachment);
        MailboxItem item = new MailboxItem();
        item.setId(3L);
        item.setUserId(1L);
        item.setMailId(500L);
        item.setAccountId(10L);
        when(mailboxMapper.findVisibleByUserAndMailAndAccount(1L, 500L, 10L)).thenReturn(item);

        var resource = attachmentService.download(9L, 10L);

        assertThat(resource.getFilename()).isEqualTo("report.txt");
        assertThat(resource.getInputStream().readAllBytes()).isEqualTo("hello".getBytes());
    }

    private MailAttachment attachment(Long id, Long mailId) {
        MailAttachment attachment = new MailAttachment();
        attachment.setId(id);
        attachment.setMailId(mailId);
        attachment.setUploaderId(1L);
        attachment.setOriginalName("report.txt");
        attachment.setMimeType("text/plain");
        attachment.setFileSize(5L);
        return attachment;
    }
}
