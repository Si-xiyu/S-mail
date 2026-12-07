package com.smartmail.internal.service;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.entity.MailAccountFolder;
import com.smartmail.account.mapper.MailAccountFolderMapper;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.internal.dto.InternalMailActionRequest;
import com.smartmail.internal.dto.SaveAiResultRequest;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalToolServiceSecurityTest {

    private MailMessageMapper mailMapper;
    private MailboxItemMapper mailboxMapper;
    private MailAiResultMapper aiResultMapper;
    private MailAccountMapper mailAccountMapper;
    private MailAccountFolderMapper folderMapper;
    private InternalToolService service;

    @BeforeEach
    void setUp() {
        mailMapper = mock(MailMessageMapper.class);
        var recipientMapper = mock(MailRecipientMapper.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        aiResultMapper = mock(MailAiResultMapper.class);
        var categoryService = mock(CategoryService.class);
        mailAccountMapper = mock(MailAccountMapper.class);
        folderMapper = mock(MailAccountFolderMapper.class);
        service = new InternalToolService(
                mailMapper, recipientMapper, mailboxMapper, aiResultMapper,
                categoryService, mailAccountMapper, folderMapper, null
        );
    }

    @Test
    void saveAiResultRejectsMailUserPairWithoutVisibleMailboxItem() {
        when(mailboxMapper.findVisibleByUserAndMail(77L, 900L)).thenReturn(null);

        assertThatThrownBy(() -> service.saveAiResult(new SaveAiResultRequest(
                900L,
                77L,
                "ANALYSIS",
                "{\"summary\":[]}",
                "SUCCEEDED"
        ))).isInstanceOf(BusinessException.class);
        verify(aiResultMapper, never()).insert(org.mockito.ArgumentMatchers.any(MailAiResult.class));
    }

    @Test
    void executeActionRejectsSetCategoryWhenCategoryIdIsMissing() {
        MailboxItem item = new MailboxItem();
        item.setId(88L);
        item.setUserId(1L);
        item.setMailId(900L);
        item.setDeletedFlag(false);
        when(mailboxMapper.selectById(88L)).thenReturn(item);

        assertThatThrownBy(() -> service.executeAction(new InternalMailActionRequest(
                1L,
                88L,
                null,
                "SET_CATEGORY",
                null,
                null,
                null,
                null,
                null,
                null
        ))).isInstanceOf(BusinessException.class);
    }

    @Test
    void listFoldersEnforcesAccountOwnershipAndSupportsArchiveAndDeleteActions() {
        when(mailAccountMapper.findByIdAndUser(9L, 1L)).thenReturn(null);
        assertThatThrownBy(() -> service.listFolders(1L, 9L)).isInstanceOf(BusinessException.class);

        MailAccount ownedAcc = new MailAccount();
        ownedAcc.setId(5L);
        ownedAcc.setUserId(1L);
        MailAccountFolder folder = new MailAccountFolder();
        folder.setId(10L);
        folder.setRemoteFolderName("INBOX");
        folder.setLocalFolder("INBOX");
        folder.setMessageCount(12);
        folder.setUnreadCount(3);
        folder.setSyncStatus("SYNCED");
        when(mailAccountMapper.findByIdAndUser(5L, 1L)).thenReturn(ownedAcc);
        when(folderMapper.listByAccount(5L)).thenReturn(List.of(folder));

        assertThat(service.listFolders(1L, 5L)).singleElement()
                .satisfies(row -> assertThat(row.get("localFolder")).isEqualTo("INBOX"));

        MailboxItem item = new MailboxItem();
        item.setId(44L);
        item.setUserId(1L);
        item.setMailId(440L);
        item.setFolder("INBOX");
        item.setDeletedFlag(false);
        when(mailboxMapper.selectById(44L)).thenReturn(item);

        service.executeAction(new InternalMailActionRequest(1L, 44L, null, "ARCHIVE", null, null, null, null, null, null));
        assertThat(item.getFolder()).isEqualTo("ARCHIVE");

        service.executeAction(new InternalMailActionRequest(1L, 44L, null, "DELETE", null, null, null, null, null, null));
        assertThat(item.getFolder()).isEqualTo("TRASH");
        assertThat(item.getOriginalFolder()).isEqualTo("ARCHIVE");

        service.executeAction(new InternalMailActionRequest(1L, 44L, null, "DELETE", null, null, null, null, null, null));
        assertThat(item.getDeletedFlag()).isTrue();
    }

    @Test
    void getThreadFiltersMessagesToVisibleItemsOwnedByUser() {
        MailboxItem visible = new MailboxItem();
        visible.setId(10L);
        visible.setMailId(100L);
        visible.setUserId(1L);
        when(mailboxMapper.findVisibleByUserAndMail(1L, 100L)).thenReturn(visible);

        MailMessage root = new MailMessage();
        root.setId(100L);
        root.setThreadId(100L);
        root.setSenderEmail("a@qq.com");
        root.setSubject("Root");
        root.setContentText("Initial message");
        root.setSentAt(LocalDateTime.now().minusHours(2));

        MailMessage hiddenReply = new MailMessage();
        hiddenReply.setId(101L);
        hiddenReply.setThreadId(100L);
        hiddenReply.setSentAt(LocalDateTime.now());

        when(mailMapper.selectById(100L)).thenReturn(root);
        when(mailMapper.findByThreadId(100L)).thenReturn(List.of(root, hiddenReply));
        when(mailboxMapper.findVisibleByUserAndMail(1L, 101L)).thenReturn(null);

        var thread = service.getThread(100L, 1L);
        assertThat(thread).singleElement().satisfies(msg -> assertThat(msg.get("mailId")).isEqualTo(100L));
    }
}
