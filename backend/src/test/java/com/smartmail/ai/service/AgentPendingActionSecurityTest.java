package com.smartmail.ai.service;

import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.dto.AgentActionExecuteRequest;
import com.smartmail.ai.dto.AgentChatRequest;
import com.smartmail.ai.entity.AgentPendingAction;
import com.smartmail.ai.mapper.AgentPendingActionMapper;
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
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentPendingActionSecurityTest {

    private AiService aiService;
    private UserSettingService settingService;
    private MailboxItemMapper mailboxMapper;
    private MailCategoryMapper categoryMapper;
    private InternalToolService internalToolService;
    private AgentPendingActionMapper pendingActionMapper;
    private MailAccountMapper mailAccountMapper;
    private AgentFacadeService facade;

    @BeforeEach
    void setUp() {
        aiService = mock(AiService.class);
        settingService = mock(UserSettingService.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        categoryMapper = mock(MailCategoryMapper.class);
        internalToolService = mock(InternalToolService.class);
        pendingActionMapper = mock(AgentPendingActionMapper.class);
        mailAccountMapper = mock(MailAccountMapper.class);
        facade = new AgentFacadeService(
                aiService, settingService, mailboxMapper, categoryMapper,
                internalToolService, pendingActionMapper, mailAccountMapper, true
        );
        UserContext.set(new CurrentUser(1L, "demo@smartmail.local", "Demo"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void chatPersistsPendingActionAndNeverAutoExecutesHighRiskActions() {
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(true);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(settingService.ensure(1L)).thenReturn(setting);

        MailboxItem item = ownedItem(88L, 1L, 5L);
        when(mailboxMapper.selectById(88L)).thenReturn(item);
        when(categoryMapper.listByUser(1L)).thenReturn(List.of());
        when(mailAccountMapper.listByUser(1L)).thenReturn(List.of());

        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "SUCCEEDED",
                "answer", "请确认永久删除该邮件",
                "toolCalls", List.of(),
                "pendingActions", List.of(Map.of(
                        "actionId", "client-supplied-id",
                        "type", "DELETE_PERMANENT",
                        "label", "永久删除",
                        "payload", Map.of("mailItemId", 88),
                        "status", "PENDING"
                ))
        ));

        var resp = facade.chat(new AgentChatRequest("s1", "CURRENT_MAIL", "永久删除", 88L, Map.of()));

        assertThat(resp.pendingActions()).singleElement().satisfies(act -> {
            assertThat(String.valueOf(act.get("actionId"))).startsWith("act_");
            assertThat(act.get("riskLevel")).isEqualTo("HIGH");
            assertThat(act.get("accountId")).isEqualTo(5L);
            assertThat(act.get("status")).isEqualTo("PENDING");
        });
        verify(pendingActionMapper).insert(any(AgentPendingAction.class));
        verify(internalToolService, never()).executeAction(any());
    }

    @Test
    void executeActionEnforcesConfirmationReplayExpiryAndServerPayload() {
        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(false);
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(settingService.ensure(1L)).thenReturn(setting);

        // 1. Rejects confirmed=false
        var unconfirmed = facade.executeAction(new AgentActionExecuteRequest("act_1", false, "ARCHIVE", Map.of()));
        assertThat(unconfirmed.status()).isEqualTo("REJECTED");
        verify(pendingActionMapper, never()).findByActionIdAndUser(any(), any());

        // 2. Rejects unknown / other user actionId
        when(pendingActionMapper.findByActionIdAndUser("act_missing", 1L)).thenReturn(null);
        var missing = facade.executeAction(new AgentActionExecuteRequest("act_missing", true, "ARCHIVE", Map.of()));
        assertThat(missing.status()).isEqualTo("REJECTED");

        // 3. Rejects already executed action (replay defense)
        AgentPendingAction done = new AgentPendingAction();
        done.setActionId("act_done");
        done.setUserId(1L);
        done.setActionType("ARCHIVE");
        done.setStatus("EXECUTED");
        done.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        when(pendingActionMapper.findByActionIdAndUser("act_done", 1L)).thenReturn(done);
        assertThat(facade.executeAction(new AgentActionExecuteRequest("act_done", true, "ARCHIVE", Map.of())).status())
                .isEqualTo("REJECTED");

        // 4. Marks expired and rejects
        AgentPendingAction expired = new AgentPendingAction();
        expired.setActionId("act_exp");
        expired.setUserId(1L);
        expired.setActionType("ARCHIVE");
        expired.setStatus("PENDING");
        expired.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(pendingActionMapper.findByActionIdAndUser("act_exp", 1L)).thenReturn(expired);
        assertThat(facade.executeAction(new AgentActionExecuteRequest("act_exp", true, "ARCHIVE", Map.of())).status())
                .isEqualTo("REJECTED");
        verify(pendingActionMapper).markStatus("act_exp", 1L, "EXPIRED");

        // 5. Executes strictly from server-stored payloadJson even if client sends tampered payload
        MailboxItem item88 = ownedItem(88L, 1L, 5L);
        when(mailboxMapper.selectById(88L)).thenReturn(item88);

        AgentPendingAction valid = new AgentPendingAction();
        valid.setActionId("act_valid");
        valid.setUserId(1L);
        valid.setMailItemId(88L);
        valid.setActionType("SET_PRIORITY");
        valid.setStatus("PENDING");
        valid.setPayloadJson("{\"mailItemId\":88,\"priority\":\"HIGH\"}");
        valid.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        when(pendingActionMapper.findByActionIdAndUser("act_valid", 1L)).thenReturn(valid);
        when(aiService.executeAction(any())).thenReturn(Map.of("status", "DELEGATED"));
        when(pendingActionMapper.markExecutedIfPending(eq("act_valid"), eq(1L), any(LocalDateTime.class))).thenReturn(1);

        var ok = facade.executeAction(new AgentActionExecuteRequest(
                "act_valid", true, "SET_PRIORITY", Map.of("mailItemId", 999, "priority", "LOW")
        ));
        assertThat(ok.status()).isEqualTo("EXECUTED");
        ArgumentCaptor<InternalMailActionRequest> captor = ArgumentCaptor.forClass(InternalMailActionRequest.class);
        verify(internalToolService).executeAction(captor.capture());
        assertThat(captor.getValue().resolvedItemId()).isEqualTo(88L);
        assertThat(captor.getValue().priority()).isEqualTo("HIGH");
    }

    private MailboxItem ownedItem(Long itemId, Long userId, Long accountId) {
        MailboxItem item = new MailboxItem();
        item.setId(itemId);
        item.setUserId(userId);
        item.setAccountId(accountId);
        item.setMailId(itemId + 100);
        item.setFolder("INBOX");
        item.setDeletedFlag(false);
        return item;
    }
}
