package com.smartmail.workspace.service;

import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.mapper.MailCategoryAssignmentMapper;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkspaceServiceBehaviorTest {

    private MailboxItemMapper mailboxItemMapper;
    private MailMessageMapper mailMessageMapper;
    private MailRecipientMapper recipientMapper;
    private MailAiResultMapper aiResultMapper;
    private MailCategoryMapper categoryMapper;
    private MailCategoryAssignmentMapper assignmentMapper;
    private MailAttachmentMapper attachmentMapper;
    private WorkspaceService workspaceService;

    @BeforeEach
    void setUp() {
        mailboxItemMapper = mock(MailboxItemMapper.class);
        mailMessageMapper = mock(MailMessageMapper.class);
        recipientMapper = mock(MailRecipientMapper.class);
        aiResultMapper = mock(MailAiResultMapper.class);
        categoryMapper = mock(MailCategoryMapper.class);
        assignmentMapper = mock(MailCategoryAssignmentMapper.class);
        attachmentMapper = mock(MailAttachmentMapper.class);
        workspaceService = new WorkspaceService(
                mailboxItemMapper,
                mailMessageMapper,
                recipientMapper,
                aiResultMapper,
                categoryMapper,
                assignmentMapper,
                attachmentMapper
        );
        UserContext.set(new CurrentUser(1L, "user@smartmail.local", "User"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void listMailItemsSecondPageKeepsMapperPageInsteadOfPaginatingTwice() {
        var item3 = mailboxItem(3L, 103L);
        var item4 = mailboxItem(4L, 104L);
        when(mailboxItemMapper.listByFolder(1L, "INBOX", 2L, 2L)).thenReturn(List.of(item3, item4));
        when(mailboxItemMapper.countByFolder(1L, "INBOX")).thenReturn(4L);
        when(mailMessageMapper.selectBatchIds(anySet())).thenReturn(List.of(
                mailMessage(103L, "Third mail"),
                mailMessage(104L, "Fourth mail")
        ));
        when(aiResultMapper.listByMailAndUser(103L, 1L)).thenReturn(List.of());
        when(aiResultMapper.listByMailAndUser(104L, 1L)).thenReturn(List.of());
        when(assignmentMapper.findByMailAndUser(103L, 1L)).thenReturn(null);
        when(assignmentMapper.findByMailAndUser(104L, 1L)).thenReturn(null);

        var page = workspaceService.listMailItems("inbox", null, null, 2, 2);

        assertThat(page.records())
                .extracting("itemId")
                .containsExactly(3L, 4L);
        assertThat(page.total()).isEqualTo(4L);
    }

    @Test
    void getMailItemDetailRejectsDeletedMailboxItem() {
        var deleted = mailboxItem(9L, 109L);
        deleted.setDeletedFlag(true);
        when(mailboxItemMapper.selectById(9L)).thenReturn(deleted);
        when(mailMessageMapper.selectById(109L)).thenReturn(mailMessage(109L, "Deleted mail"));
        when(recipientMapper.selectList(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        when(aiResultMapper.listByMailAndUser(109L, 1L)).thenReturn(List.of());
        when(assignmentMapper.findByMailAndUser(109L, 1L)).thenReturn(null);
        when(attachmentMapper.listByMailId(109L)).thenReturn(List.of());

        assertThatThrownBy(() -> workspaceService.getMailItemDetail(9L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void getMailItemDetailParsesAnalysisResultTypeAndRiskHints() {
        AiAnalysisTaskMapper taskMapper = mock(AiAnalysisTaskMapper.class);
        UserSettingService settingService = mock(UserSettingService.class);
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        when(settingService.findOrDefault(1L)).thenReturn(setting);

        WorkspaceService richService = new WorkspaceService(
                mailboxItemMapper,
                mailMessageMapper,
                recipientMapper,
                aiResultMapper,
                categoryMapper,
                assignmentMapper,
                attachmentMapper,
                taskMapper,
                settingService
        );

        var item = mailboxItem(15L, 200L);
        when(mailboxItemMapper.selectById(15L)).thenReturn(item);
        when(mailMessageMapper.selectById(200L)).thenReturn(mailMessage(200L, "Verify account"));
        when(recipientMapper.selectList(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        when(attachmentMapper.listByMailId(200L)).thenReturn(List.of());
        MailCategory cat = new MailCategory();
        cat.setId(5L);
        cat.setName("课程");
        cat.setColor("#4f46e5");
        when(assignmentMapper.listCategoriesByMailAndUser(200L, 1L)).thenReturn(List.of(cat));

        MailAiResult aiResult = new MailAiResult();
        aiResult.setResultType("ANALYSIS");
        aiResult.setStatus("SUCCEEDED");
        aiResult.setResultJson("{\"summary\":[\"要点一\",\"要点二\"],\"riskLevel\":\"HIGH\",\"riskHints\":[\"包含外部链接\"],\"junk\":false,\"priorityScore\":88}");
        when(aiResultMapper.listByMailAndUser(200L, 1L)).thenReturn(List.of(aiResult));
        AiAnalysisTask task = new AiAnalysisTask();
        task.setStatus("SUCCEEDED");
        when(taskMapper.findLatestByItemAndUser(15L, 1L)).thenReturn(task);

        var detail = richService.getMailItemDetail(15L);

        assertThat(detail.analysis().status()).isEqualTo("SUCCEEDED");
        assertThat(detail.analysis().summary()).containsExactly("要点一", "要点二");
        assertThat(detail.analysis().riskLevel()).isEqualTo("HIGH");
        assertThat(detail.analysis().riskHints()).containsExactly("包含外部链接");
        assertThat(detail.analysis().priorityScore()).isEqualTo(88);
        assertThat(detail.analysis().categories()).extracting("name").containsExactly("课程");
    }

    @Test
    void listMailItemsWithKeywordQueriesAllFolderItemsBeforePaging() {
        var item1 = mailboxItem(1L, 101L);
        var item2 = mailboxItem(2L, 102L);
        when(mailboxItemMapper.listAllByFolder(1L, "INBOX")).thenReturn(List.of(item1, item2));
        when(mailMessageMapper.selectById(101L)).thenReturn(mailMessage(101L, "Regular mail"));
        when(mailMessageMapper.selectById(102L)).thenReturn(mailMessage(102L, "Target keyword mail"));
        when(mailMessageMapper.selectBatchIds(anySet())).thenReturn(List.of(mailMessage(102L, "Target keyword mail")));

        var page = workspaceService.listMailItems("inbox", null, "target", 1, 1);

        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.records()).extracting("itemId").containsExactly(2L);
    }

    @Test
    void getMailItemDetailRejectsItemOutsideRequestedMailbox() {
        MailboxItem item = mailboxItem(15L, 200L);
        item.setAccountId(10L);
        when(mailboxItemMapper.selectById(15L)).thenReturn(item);

        assertThatThrownBy(() -> workspaceService.getMailItemDetail(15L, 11L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
        org.mockito.Mockito.verify(mailboxItemMapper, org.mockito.Mockito.never()).updateById(org.mockito.ArgumentMatchers.any(MailboxItem.class));
    }

    @Test
    void getMailItemDetailInMailboxScopeReadsWithoutMarkingAsRead() {
        MailboxItem item = mailboxItem(16L, 201L);
        item.setAccountId(10L);
        item.setReadFlag(false);
        when(mailboxItemMapper.selectById(16L)).thenReturn(item);
        when(mailMessageMapper.selectById(201L)).thenReturn(mailMessage(201L, "Unread mail"));
        when(recipientMapper.selectList(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        when(aiResultMapper.listByMailAndUser(201L, 1L)).thenReturn(List.of());
        when(assignmentMapper.findByMailAndUser(201L, 1L)).thenReturn(null);
        when(attachmentMapper.listByMailId(201L)).thenReturn(List.of());

        var detail = workspaceService.getMailItemDetail(16L, 10L);

        assertThat(detail.read()).isFalse();
        org.mockito.Mockito.verify(mailboxItemMapper, org.mockito.Mockito.never()).updateById(org.mockito.ArgumentMatchers.any(MailboxItem.class));
    }

    private MailboxItem mailboxItem(Long itemId, Long mailId) {
        MailboxItem item = new MailboxItem();
        item.setId(itemId);
        item.setUserId(1L);
        item.setMailId(mailId);
        item.setFolder("INBOX");
        item.setReadFlag(false);
        item.setStarFlag(false);
        item.setDeletedFlag(false);
        item.setPriority("NORMAL");
        item.setReceivedAt(LocalDateTime.now());
        return item;
    }

    private MailMessage mailMessage(Long id, String subject) {
        MailMessage message = new MailMessage();
        message.setId(id);
        message.setSenderEmail("sender@smartmail.local");
        message.setSubject(subject);
        message.setContentText("Message body for " + subject);
        message.setHasAttachment(false);
        message.setSentAt(LocalDateTime.now());
        return message;
    }
}
