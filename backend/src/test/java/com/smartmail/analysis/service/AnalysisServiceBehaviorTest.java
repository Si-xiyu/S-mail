package com.smartmail.analysis.service;

import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnalysisServiceBehaviorTest {

    @Test
    void processOneMarksTaskDisabledAndSkipsAgentWhenUserAiDisabled() {
        AiAnalysisTaskMapper taskMapper = mock(AiAnalysisTaskMapper.class);
        AiService aiService = mock(AiService.class);
        UserSettingService settingService = mock(UserSettingService.class);
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(false);
        when(settingService.ensure(7L)).thenReturn(setting);

        AnalysisService service = new AnalysisService(
                taskMapper,
                aiService,
                mock(MailboxItemMapper.class),
                mock(MailMessageMapper.class),
                mock(MailRecipientMapper.class),
                mock(MailAttachmentMapper.class),
                mock(MailCategoryMapper.class),
                mock(CategoryService.class),
                mock(MailAiResultMapper.class),
                settingService,
                null,
                true
        );

        AiAnalysisTask task = new AiAnalysisTask();
        task.setId(11L);
        task.setItemId(22L);
        task.setMailId(33L);
        task.setUserId(7L);
        task.setStatus("PENDING");

        service.processOne(task);

        assertThat(task.getStatus()).isEqualTo("DISABLED");
        verify(aiService, never()).analyzeMail(any());
        verify(taskMapper).updateById(task);
    }

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    @Test
    void createTaskDeduplicatesPendingTasksAndReanalyzeFiltersByAccount() {
        AiAnalysisTaskMapper taskMapper = mock(AiAnalysisTaskMapper.class);
        MailboxItemMapper mailboxMapper = mock(MailboxItemMapper.class);
        AiService aiService = mock(AiService.class);
        UserSettingService settingService = mock(UserSettingService.class);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        when(settingService.ensure(1L)).thenReturn(setting);

        AnalysisService service = new AnalysisService(
                taskMapper, aiService, mailboxMapper, mock(MailMessageMapper.class),
                mock(MailRecipientMapper.class), mock(MailAttachmentMapper.class),
                mock(MailCategoryMapper.class), mock(CategoryService.class),
                mock(MailAiResultMapper.class), settingService, null, true
        );

        AiAnalysisTask pending = new AiAnalysisTask();
        pending.setStatus("PENDING");
        when(taskMapper.findLatestByItemAndUser(10L, 1L)).thenReturn(pending);
        service.createTask(10L, 100L, 1L, 5L);
        verify(taskMapper, never()).insert(any(AiAnalysisTask.class));

        UserContext.set(new CurrentUser(1L, "user@smartmail.local", "User"));
        MailboxItem qqItem = new MailboxItem();
        qqItem.setId(20L);
        qqItem.setMailId(200L);
        qqItem.setAccountId(5L);
        qqItem.setFolder("INBOX");
        qqItem.setReceivedAt(LocalDateTime.now());
        MailboxItem localItem = new MailboxItem();
        localItem.setId(21L);
        localItem.setMailId(201L);
        localItem.setAccountId(1L);
        localItem.setFolder("INBOX");
        localItem.setReceivedAt(LocalDateTime.now());
        when(mailboxMapper.listVisibleByUser(1L)).thenReturn(List.of(qqItem, localItem));
        when(taskMapper.findLatestByItemAndUser(20L, 1L)).thenReturn(null);

        var summary = service.reanalyzeRecent(10, 5L);
        assertThat(summary.get("queuedCount")).isEqualTo(1);
        verify(taskMapper).insert(any(AiAnalysisTask.class));
    }
}
