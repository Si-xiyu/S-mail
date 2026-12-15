package com.smartmail.analysis.service;

import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.Test;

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
}
