package com.smartmail;

import com.smartmail.ai.dto.AgentHealthResponse;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.ai.service.AgentFacadeService;
import com.smartmail.ai.service.AiService;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.analysis.service.AnalysisService;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.internal.service.InternalToolService;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.dto.UpdateUserSettingRequest;
import com.smartmail.user.dto.UserSettingResponse;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.mapper.UserSettingMapper;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserLlmSettingsTest {

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    @Test
    void apiKeyCryptoEncryptsDecryptsAndMasks() {
        ApiKeyCryptoService crypto = new ApiKeyCryptoService("unit-test-secret");
        String cipher = crypto.encrypt("sk-1234567890abcdef");
        assertNotNull(cipher);
        assertTrue(cipher.startsWith("enc:v1:"));
        assertFalse(cipher.contains("sk-123456"));
        assertEquals("sk-1234567890abcdef", crypto.decrypt(cipher));
        assertEquals("sk-1****cdef", crypto.mask("sk-1234567890abcdef"));
        assertEquals("****", crypto.mask("short"));
    }

    @Test
    void userSettingServiceSavesPreservesClearsAndValidatesUrl() {
        UserSettingMapper mapper = mock(UserSettingMapper.class);
        UserSetting stored = new UserSetting();
        stored.setId(1L);
        stored.setUserId(10L);
        stored.setAiEnabled(true);
        stored.setAgentAutoWriteEnabled(false);
        when(mapper.findByUserId(10L)).thenReturn(stored);

        UserSettingService service = new UserSettingService(mapper, new ApiKeyCryptoService("test-secret"));

        assertThrows(BusinessException.class, () -> service.update(10L, new UpdateUserSettingRequest(
                null, null, "DEEPSEEK", "ftp://bad.example.com", "deepseek-chat", "sk-abc123456", false
        )));

        UserSettingResponse saved = service.update(10L, new UpdateUserSettingRequest(
                true, false, "DEEPSEEK", "https://api.deepseek.com/v1/", "deepseek-chat", "sk-mysecret1234", false
        ));
        assertTrue(Boolean.TRUE.equals(saved.hasApiKey()));
        assertEquals("sk-m****1234", saved.apiKeyMasked());
        assertEquals("https://api.deepseek.com/v1", saved.llmBaseUrl());
        assertNotNull(stored.getLlmApiKeyEncrypted());
        assertFalse(stored.getLlmApiKeyEncrypted().contains("sk-mysecret1234"));

        // Updating model while leaving key blank preserves existing key
        UserSettingResponse preserved = service.update(10L, new UpdateUserSettingRequest(
                null, null, "DEEPSEEK", "https://api.deepseek.com/v1", "deepseek-reasoner", "", false
        ));
        assertTrue(Boolean.TRUE.equals(preserved.hasApiKey()));
        assertEquals("deepseek-reasoner", preserved.llmModel());

        Map<String, Object> pluginConfig = service.buildPluginConfig(stored, true);
        assertEquals(true, pluginConfig.get("llmEnabled"));
        assertEquals("sk-mysecret1234", pluginConfig.get("apiKey"));

        // Clearing key removes encrypted key
        UserSettingResponse cleared = service.update(10L, new UpdateUserSettingRequest(
                null, null, null, null, null, null, true
        ));
        assertFalse(Boolean.TRUE.equals(cleared.hasApiKey()));
        assertNull(cleared.apiKeyMasked());
        assertNull(stored.getLlmApiKeyEncrypted());
    }

    @Test
    void readingSettingsDoesNotInsertDefaultRow() {
        UserSettingMapper mapper = mock(UserSettingMapper.class);
        when(mapper.findByUserId(99L)).thenReturn(null);
        UserSettingService service = new UserSettingService(mapper, new ApiKeyCryptoService("secret"));

        UserSetting setting = service.findOrDefault(99L);

        assertEquals(Boolean.TRUE, setting.getAiEnabled());
        assertEquals(99L, setting.getUserId());
        verify(mapper, never()).insert(any(UserSetting.class));
    }

    @Test
    void agentHealthReflectsPerUserConfiguredLlm() {
        UserContext.set(new CurrentUser(7L, "user7@smartmail.local", "user7"));
        AiService aiService = mock(AiService.class);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(aiService.checkHealth()).thenReturn(Map.of("status", "UP", "pluginVersion", "0.1.0", "capabilities", Map.of("llm", true)));

        UserSettingMapper settingMapper = mock(UserSettingMapper.class);
        ApiKeyCryptoService crypto = new ApiKeyCryptoService("secret");
        UserSetting setting = new UserSetting();
        setting.setUserId(7L);
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(false);
        setting.setLlmProvider("DEEPSEEK");
        setting.setLlmBaseUrl("https://api.deepseek.com/v1");
        setting.setLlmModel("deepseek-chat");
        setting.setLlmApiKeyEncrypted(crypto.encrypt("sk-user-key-9999"));
        when(settingMapper.findByUserId(7L)).thenReturn(setting);

        UserSettingService settingService = new UserSettingService(settingMapper, crypto);
        AgentFacadeService facade = new AgentFacadeService(
                aiService,
                settingService,
                mock(MailboxItemMapper.class),
                mock(MailCategoryMapper.class),
                mock(InternalToolService.class),
                mock(com.smartmail.bot.service.BotSessionService.class),
                true
        );

        AgentHealthResponse health = facade.health();
        assertTrue(health.llmConfigured());
        assertEquals("DEEPSEEK", health.provider());
        assertEquals("deepseek-chat", health.model());
    }

    @Test
    void reanalyzeRecentQueuesNonPendingInboxAndJunkItems() {
        UserContext.set(new CurrentUser(5L, "user5@smartmail.local", "user5"));
        AiAnalysisTaskMapper taskMapper = mock(AiAnalysisTaskMapper.class);
        AiService aiService = mock(AiService.class);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        MailboxItemMapper itemMapper = mock(MailboxItemMapper.class);
        UserSettingMapper settingMapper = mock(UserSettingMapper.class);
        UserSetting setting = new UserSetting();
        setting.setUserId(5L);
        setting.setAiEnabled(true);
        when(settingMapper.findByUserId(5L)).thenReturn(setting);

        MailboxItem inbox1 = new MailboxItem();
        inbox1.setId(101L);
        inbox1.setMailId(201L);
        inbox1.setUserId(5L);
        inbox1.setFolder("INBOX");
        inbox1.setReceivedAt(LocalDateTime.now());

        MailboxItem inbox2 = new MailboxItem();
        inbox2.setId(102L);
        inbox2.setMailId(202L);
        inbox2.setUserId(5L);
        inbox2.setFolder("INBOX");
        inbox2.setReceivedAt(LocalDateTime.now().minusHours(1));

        MailboxItem sent = new MailboxItem();
        sent.setId(103L);
        sent.setMailId(203L);
        sent.setUserId(5L);
        sent.setFolder("SENT");
        sent.setReceivedAt(LocalDateTime.now());

        when(itemMapper.listVisibleByUser(5L)).thenReturn(List.of(inbox1, inbox2, sent));
        AiAnalysisTask pending = new AiAnalysisTask();
        pending.setStatus("PENDING");
        when(taskMapper.findLatestByItemAndUser(101L, 5L)).thenReturn(pending);
        when(taskMapper.findLatestByItemAndUser(102L, 5L)).thenReturn(null);

        AnalysisService analysisService = new AnalysisService(
                taskMapper,
                aiService,
                itemMapper,
                mock(MailMessageMapper.class),
                mock(MailRecipientMapper.class),
                mock(MailAttachmentMapper.class),
                mock(MailCategoryMapper.class),
                mock(CategoryService.class),
                mock(MailAiResultMapper.class),
                new UserSettingService(settingMapper),
                null,
                true
        );

        Map<String, Object> result = analysisService.reanalyzeRecent(10);
        assertEquals(2, result.get("checkedCount"));
        assertEquals(1, result.get("queuedCount"));
        verify(taskMapper, times(1)).insert(any(AiAnalysisTask.class));
    }
}
