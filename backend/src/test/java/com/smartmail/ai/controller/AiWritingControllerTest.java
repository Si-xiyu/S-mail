package com.smartmail.ai.controller;

import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.dto.UpdateUserSettingRequest;
import com.smartmail.user.dto.UserSettingResponse;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.mapper.UserSettingMapper;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AiWritingControllerTest {

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    @Test
    void preSendCheckShortCircuitsWhenDisabledInUserSetting() {
        UserContext.set(new CurrentUser(1L, "demo@smartmail.local", "demo"));
        AiService aiService = mock(AiService.class);
        when(aiService.isGloballyEnabled()).thenReturn(true);

        UserSettingMapper settingMapper = mock(UserSettingMapper.class);
        UserSetting setting = new UserSetting();
        setting.setUserId(1L);
        setting.setAiEnabled(true);
        setting.setPreSendCheckEnabled(false);
        when(settingMapper.findByUserId(1L)).thenReturn(setting);

        UserSettingService settingService = new UserSettingService(settingMapper, new ApiKeyCryptoService("secret"));
        AiWritingController controller = new AiWritingController(
                aiService,
                settingService,
                mock(MailboxItemMapper.class),
                mock(MailMessageMapper.class),
                mock(MailAiResultMapper.class),
                true
        );

        ApiResponse<Map<String, Object>> res = controller.preSendCheck(Map.of(
                "subject", "报告",
                "content", "请看附件",
                "attachmentCount", 0
        ));
        assertEquals(0, res.code());
        assertEquals(false, res.data().get("needsAttention"));
        assertEquals("disabled", res.data().get("mode"));
        verify(aiService, never()).preSendCheck(any());
    }

    @Test
    void userSettingDefaultsAndUpdatesPreSendCheckFlag() {
        UserSettingMapper mapper = mock(UserSettingMapper.class);
        when(mapper.findByUserId(9L)).thenReturn(null);
        UserSettingService service = new UserSettingService(mapper, new ApiKeyCryptoService("secret"));

        UserSetting created = service.ensure(9L);
        assertTrue(Boolean.TRUE.equals(created.getPreSendCheckEnabled()));

        when(mapper.findByUserId(9L)).thenReturn(created);
        UserSettingResponse updated = service.update(9L, new UpdateUserSettingRequest(
                null, null, null, null, null, null, null, false
        ));
        assertFalse(Boolean.TRUE.equals(updated.preSendCheckEnabled()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void composeAndBriefingForwardPerUserPluginConfigAndInboxMails() {
        UserContext.set(new CurrentUser(2L, "demo@smartmail.local", "demo"));
        AiService aiService = mock(AiService.class);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(aiService.composeMail(any())).thenReturn(Map.of("subject", "主题", "content", "正文", "mode", "llm"));
        when(aiService.dailyBriefing(any())).thenReturn(Map.of("overview", "今日概览", "highlights", List.of(), "todos", List.of()));

        UserSettingMapper settingMapper = mock(UserSettingMapper.class);
        ApiKeyCryptoService crypto = new ApiKeyCryptoService("secret");
        UserSetting setting = new UserSetting();
        setting.setUserId(2L);
        setting.setAiEnabled(true);
        setting.setPreSendCheckEnabled(true);
        setting.setLlmProvider("DEEPSEEK");
        setting.setLlmBaseUrl("https://api.deepseek.com/v1");
        setting.setLlmModel("deepseek-chat");
        setting.setLlmApiKeyEncrypted(crypto.encrypt("sk-user-compose-key"));
        when(settingMapper.findByUserId(2L)).thenReturn(setting);

        MailboxItemMapper itemMapper = mock(MailboxItemMapper.class);
        MailboxItem inbox = new MailboxItem();
        inbox.setId(11L);
        inbox.setMailId(101L);
        inbox.setUserId(2L);
        inbox.setFolder("INBOX");
        inbox.setReadFlag(false);
        inbox.setPriority("HIGH");
        inbox.setReceivedAt(LocalDateTime.now());
        when(itemMapper.listVisibleByUser(2L)).thenReturn(List.of(inbox));

        MailMessageMapper msgMapper = mock(MailMessageMapper.class);
        MailMessage msg = new MailMessage();
        msg.setId(101L);
        msg.setSenderEmail("teacher@smartmail.local");
        msg.setSubject("体系结构实验");
        msg.setContentText("请在周五前完成实验报告提交。");
        when(msgMapper.selectBatchIds(any())).thenReturn(List.of(msg));

        MailAiResultMapper aiResultMapper = mock(MailAiResultMapper.class);
        MailAiResult aiResult = new MailAiResult();
        aiResult.setResultType("ANALYSIS");
        aiResult.setResultJson("{\"summary\":[\"周五前提交实验报告\"]}");
        when(aiResultMapper.listByMailAndUser(101L, 2L)).thenReturn(List.of(aiResult));

        AiWritingController controller = new AiWritingController(
                aiService,
                new UserSettingService(settingMapper, crypto),
                itemMapper,
                msgMapper,
                aiResultMapper,
                true
        );

        controller.compose(Map.of("intent", "请假申请", "tone", "FORMAL", "language", "ZH"));
        ArgumentCaptor<Map<String, Object>> composeCaptor = ArgumentCaptor.forClass(Map.class);
        verify(aiService).composeMail(composeCaptor.capture());
        Map<String, Object> composePlugin = (Map<String, Object>) composeCaptor.getValue().get("pluginConfig");
        assertEquals("sk-user-compose-key", composePlugin.get("apiKey"));

        controller.dailyBriefing();
        ArgumentCaptor<Map<String, Object>> briefCaptor = ArgumentCaptor.forClass(Map.class);
        verify(aiService).dailyBriefing(briefCaptor.capture());
        List<Map<String, Object>> mails = (List<Map<String, Object>>) briefCaptor.getValue().get("mails");
        assertEquals(1, mails.size());
        assertEquals(11L, mails.get(0).get("mailItemId"));
        assertEquals(List.of("周五前提交实验报告"), mails.get(0).get("summary"));
    }
}
