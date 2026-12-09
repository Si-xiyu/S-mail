package com.smartmail.ai.service;

import com.smartmail.ai.dto.AgentActionExecuteRequest;
import com.smartmail.ai.dto.AgentChatRequest;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.service.BotRoundPersistResult;
import com.smartmail.bot.service.BotSessionService;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.internal.dto.InternalMailActionRequest;
import com.smartmail.internal.service.InternalToolService;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentFacadeAndControllerTest {

    private AiService aiService;
    private UserSettingService settingService;
    private MailboxItemMapper mailboxMapper;
    private MailCategoryMapper categoryMapper;
    private InternalToolService internalToolService;
    private BotSessionService botSessionService;
    private BotSession session;
    private AgentFacadeService facade;

    @BeforeEach
    void setUp() {
        aiService = mock(AiService.class);
        settingService = mock(UserSettingService.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        categoryMapper = mock(MailCategoryMapper.class);
        internalToolService = mock(InternalToolService.class);
        botSessionService = mock(BotSessionService.class);
        session = new BotSession();
        session.setId(100L);
        session.setUserId(1L);
        when(botSessionService.persistRound(any(), any(), anyString(), any(), anyString(), any()))
                .thenAnswer(invocation -> {
                    Runnable inTransactionActions = invocation.getArgument(3);
                    if (inTransactionActions != null) {
                        inTransactionActions.run();
                    }
                    return new BotRoundPersistResult(session, true);
                });
        when(categoryMapper.listByUser(1L)).thenReturn(List.of());
        facade = new AgentFacadeService(aiService, settingService, mailboxMapper, categoryMapper,
                internalToolService, botSessionService, true);
        UserContext.set(new CurrentUser(1L, "demo@smartmail.local", "Demo"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void chatReturnsDisabledWhenUserAiPluginDisabled() {
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(false);
        setting.setAgentAutoWriteEnabled(false);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(settingService.ensure(1L)).thenReturn(setting);

        var resp = facade.chat(new AgentChatRequest("s1", "CURRENT_MAIL", "总结一下", 88L, Map.of()));

        assertThat(resp.status()).isEqualTo("DISABLED");
        verify(aiService, never()).chat(any());
    }

    @Test
    void chatAutoExecutesWhitelistedActionWhenAutoWriteEnabled() {
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(true);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(settingService.ensure(1L)).thenReturn(setting);

        MailboxItem item = new MailboxItem();
        item.setId(88L);
        item.setUserId(1L);
        item.setDeletedFlag(false);
        when(mailboxMapper.selectById(88L)).thenReturn(item);

        MailCategory cat = new MailCategory();
        cat.setId(10L);
        cat.setName("课程");
        when(categoryMapper.listByUser(1L)).thenReturn(List.of(cat));

        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "SUCCEEDED",
                "answer", "已准备设置高优先级。",
                "toolCalls", List.of(),
                "pendingActions", List.of(Map.of(
                        "actionId", "s1:88:SET_PRIORITY",
                        "type", "SET_PRIORITY",
                        "label", "设置优先级: HIGH",
                        "payload", Map.of("mailItemId", 88, "priority", "HIGH"),
                        "status", "PENDING"
                ))
        ));

        var resp = facade.chat(new AgentChatRequest("s1", "CURRENT_MAIL", "设为高优先级", 88L, Map.of()));

        assertThat(resp.status()).isEqualTo("SUCCEEDED");
        assertThat(resp.pendingActions()).singleElement().satisfies(action ->
                assertThat(action.get("status")).isEqualTo("EXECUTED"));
        verify(internalToolService).executeAction(any(InternalMailActionRequest.class));
    }

    @Test
    void assistantPersistenceFailureReturnsRetryableAndKeepsUserTurn() {
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(false);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(settingService.ensure(1L)).thenReturn(setting);
        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "SUCCEEDED",
                "answer", "助手回答",
                "toolCalls", List.of(),
                "pendingActions", List.of()
        ));
        when(botSessionService.persistRound(any(), any(), anyString(), any(), anyString(), any()))
                .thenAnswer(invocation -> {
                    Runnable inTransactionActions = invocation.getArgument(3);
                    if (inTransactionActions != null) {
                        inTransactionActions.run();
                    }
                    return new BotRoundPersistResult(session, false);
                });

        var resp = facade.chat(new AgentChatRequest("s1", "GLOBAL", "用户问题", null, Map.of()));

        assertThat(resp.status()).isEqualTo("PARTIAL");
        assertThat(resp.retryable()).isTrue();
        assertThat(resp.botSessionId()).isEqualTo(100L);
        assertThat(resp.answer()).isEqualTo("助手回答");
        verify(botSessionService).persistRound(any(), any(), anyString(), any(), anyString(), any());
    }

    @Test
    void executeActionRunsInternalToolWhenAgentDelegates() {
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(false);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(settingService.ensure(1L)).thenReturn(setting);

        MailboxItem item = new MailboxItem();
        item.setId(88L);
        item.setUserId(1L);
        item.setDeletedFlag(false);
        when(mailboxMapper.selectById(88L)).thenReturn(item);

        when(aiService.executeAction(any())).thenReturn(Map.of(
                "status", "DELEGATED",
                "execution", "BACKEND_REQUIRED",
                "backendOperation", Map.of(
                        "method", "POST",
                        "path", "/internal/v1/tools/mail-actions/execute",
                        "payload", Map.of("mailItemId", 88, "priority", "HIGH")
                )
        ));

        var resp = facade.executeAction(new AgentActionExecuteRequest(
                "s1:88:SET_PRIORITY", true, "SET_PRIORITY", Map.of("mailItemId", 88, "priority", "HIGH")
        ));

        assertThat(resp.status()).isEqualTo("EXECUTED");
        assertThat(resp.execution()).isEqualTo("COMPLETED");
        verify(internalToolService).executeAction(any(InternalMailActionRequest.class));
    }
}
