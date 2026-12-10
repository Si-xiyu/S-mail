package com.smartmail.ai.service;

import com.smartmail.ai.dto.AgentActionExecuteRequest;
import com.smartmail.ai.dto.AgentActionExecuteResponse;
import com.smartmail.ai.dto.AgentChatRequest;
import com.smartmail.ai.dto.AgentChatResponse;
import com.smartmail.ai.dto.AgentHealthResponse;
import com.smartmail.bot.service.BotRoundPersistResult;
import com.smartmail.bot.service.BotSessionService;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.internal.dto.InternalMailActionRequest;
import com.smartmail.internal.service.InternalToolService;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class AgentFacadeService {
    private final AiService aiService;
    private final UserSettingService userSettingService;
    private final MailboxItemMapper mailboxItemMapper;
    private final MailCategoryMapper categoryMapper;
    private final InternalToolService internalToolService;
    private final BotSessionService botSessionService;
    private final boolean llmEnabled;

    public AgentFacadeService(
            AiService aiService,
            UserSettingService userSettingService,
            MailboxItemMapper mailboxItemMapper,
            MailCategoryMapper categoryMapper,
            InternalToolService internalToolService,
            BotSessionService botSessionService,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this.aiService = aiService;
        this.userSettingService = userSettingService;
        this.mailboxItemMapper = mailboxItemMapper;
        this.categoryMapper = categoryMapper;
        this.internalToolService = internalToolService;
        this.botSessionService = botSessionService;
        this.llmEnabled = llmEnabled;
    }

    @SuppressWarnings("unchecked")
    public AgentHealthResponse health() {
        Long userId = UserContext.requireUserId();
        UserSetting setting = userSettingService.ensure(userId);
        Map<String, Object> raw = aiService.checkHealth();
        String status = stringValue(raw.get("status"), "DOWN");
        boolean reachable = "UP".equalsIgnoreCase(status);
        Map<String, Object> capabilities = raw.get("capabilities") instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();
        Map<String, Object> llmUsage = raw.get("llmUsage") instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();
        boolean llmConfigured = userSettingService.isLlmConfigured(setting);
        String provider = llmConfigured
                ? (setting.getLlmProvider() != null && !setting.getLlmProvider().isBlank() ? setting.getLlmProvider().trim() : "OPENAI_COMPAT")
                : "RULES";
        String model = llmConfigured && setting.getLlmModel() != null && !setting.getLlmModel().isBlank()
                ? setting.getLlmModel().trim()
                : "deterministic-rules-v2";
        return new AgentHealthResponse(
                aiService.isGloballyEnabled(),
                Boolean.TRUE.equals(setting.getAiEnabled()),
                Boolean.TRUE.equals(setting.getAgentAutoWriteEnabled()),
                reachable,
                status,
                stringValue(raw.get("pluginVersion"), "0.1.0"),
                provider,
                model,
                llmConfigured,
                capabilities,
                llmUsage
        );
    }

    @SuppressWarnings("unchecked")
    public AgentChatResponse chat(AgentChatRequest request) {
        Long userId = UserContext.requireUserId();
        String sessionId = request.sessionId() != null && !request.sessionId().isBlank()
                ? request.sessionId()
                : "as_" + UUID.randomUUID().toString().substring(0, 8);
        UserSetting setting = userSettingService.ensure(userId);
        Long botSessionId = request.botSessionId();
        if (botSessionId != null) {
            // 先校验归属；无效或越权一律 404，且不调用 Agent。
            botSessionService.requireOwned(userId, botSessionId);
        }
        if (!aiService.isGloballyEnabled() || !Boolean.TRUE.equals(setting.getAiEnabled())) {
            String disabledAnswer = "AI 插件当前已关闭，基础邮件模式仍可正常使用。";
            BotRoundPersistResult persisted = botSessionService.persistRound(
                    userId, botSessionId, request.message(), null, disabledAnswer, List.of());
            boolean retryable = !persisted.assistantPersisted();
            return new AgentChatResponse(
                    sessionId,
                    retryable ? "PARTIAL" : "DISABLED",
                    disabledAnswer,
                    List.<Map<String, Object>>of(),
                    List.<Map<String, Object>>of(),
                    persisted.session().getId(),
                    retryable
            );
        }

        String scope = "GLOBAL".equalsIgnoreCase(request.scope()) ? "GLOBAL" : "CURRENT_MAIL";
        Map<String, Object> context = new LinkedHashMap<>();
        if (request.context() != null) {
            context.putAll(request.context());
        }
        Long mailItemId = request.mailItemId() != null
                ? request.mailItemId()
                : toLong(context.get("mailItemId"));

        if ("CURRENT_MAIL".equals(scope)) {
            if (mailItemId == null) {
                throw new BusinessException(400, "CURRENT_MAIL 对话必须提供 mailItemId");
            }
            requireOwnedItem(userId, mailItemId);
            context.put("mailItemId", mailItemId);
        }

        List<Map<String, Object>> userCategories = categoryMapper.listByUser(userId).stream()
                .map(c -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", c.getId());
                    row.put("name", c.getName());
                    return row;
                })
                .toList();
        context.put("userCategories", userCategories);

        boolean autoWrite = Boolean.TRUE.equals(setting.getAgentAutoWriteEnabled());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        payload.put("userId", userId);
        payload.put("scope", scope);
        payload.put("message", request.message());
        payload.put("context", context);
        payload.put("toolPolicy", Map.of(
                "readToolsAutoAllowed", true,
                "writeToolsRequireConfirmation", !autoWrite,
                "agentAutoWriteEnabled", autoWrite
        ));
        Map<String, Object> pluginConfig = userSettingService.buildPluginConfig(setting, llmEnabled);
        if (pluginConfig == null || pluginConfig.isEmpty()) {
            pluginConfig = Map.of(
                    "aiPluginEnabled", true,
                    "llmEnabled", llmEnabled,
                    "ragEnabled", true
            );
        }
        payload.put("pluginConfig", pluginConfig);

        Map<String, Object> raw = aiService.chat(payload);
        String status = stringValue(raw.get("status"), "FAILED");
        String answer = stringValue(raw.get("answer"), "");
        String mode = stringValue(raw.get("mode"), "rules-fallback");
        String provider = raw.get("provider") != null ? String.valueOf(raw.get("provider")) : "RULES";
        String model = raw.get("model") != null ? String.valueOf(raw.get("model")) : "deterministic-rules-v2";
        String fallbackReason = raw.get("fallbackReason") != null ? String.valueOf(raw.get("fallbackReason")) : null;
        List<Map<String, Object>> toolCalls = raw.get("toolCalls") instanceof List<?> list
                ? (List<Map<String, Object>>) list
                : List.of();
        List<Map<String, Object>> pendingActions = raw.get("pendingActions") instanceof List<?> list
                ? new ArrayList<>((List<Map<String, Object>>) list)
                : new ArrayList<>();

        if (autoWrite && !pendingActions.isEmpty()) {
            final List<Map<String, Object>> actionResults = pendingActions;
            Runnable inTransactionActions = () -> executeAutoActions(userId, actionResults);
            answer = answer + "（已根据“自动执行写操作”设置自动完成操作）";
            BotRoundPersistResult persisted = botSessionService.persistRound(
                    userId, botSessionId, request.message(), inTransactionActions, answer, toolCalls);
            boolean retryable = !persisted.assistantPersisted();
            return new AgentChatResponse(sessionId, retryable ? "PARTIAL" : status, answer, mode, provider, model,
                    fallbackReason, toolCalls, actionResults, persisted.session().getId(), retryable);
        }

        BotRoundPersistResult persisted = botSessionService.persistRound(
                userId, botSessionId, request.message(), null, answer, toolCalls);
        boolean retryable = !persisted.assistantPersisted();
        return new AgentChatResponse(sessionId, retryable ? "PARTIAL" : status, answer, mode, provider, model,
                fallbackReason, toolCalls, pendingActions, persisted.session().getId(), retryable);
    }

    /**
     * 自动执行写操作。动作与用户轮次同事务提交，保证不会出现动作已生效但聊天无记录。
     */
    @SuppressWarnings("unchecked")
    private void executeAutoActions(Long userId, List<Map<String, Object>> pendingActions) {
        for (int i = 0; i < pendingActions.size(); i++) {
            Map<String, Object> mutable = new LinkedHashMap<>(pendingActions.get(i));
            String type = stringValue(mutable.get("type"), "");
            Map<String, Object> actionPayload = mutable.get("payload") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map
                    : Map.of();
            try {
                executeBackendAction(userId, type, actionPayload);
                mutable.put("status", "EXECUTED");
                mutable.put("execution", "COMPLETED");
            } catch (Exception ex) {
                mutable.put("status", "FAILED");
                mutable.put("error", ex.getMessage());
            }
            pendingActions.set(i, mutable);
        }
    }

    @SuppressWarnings("unchecked")
    public AgentActionExecuteResponse executeAction(AgentActionExecuteRequest request) {
        Long userId = UserContext.requireUserId();
        UserSetting setting = userSettingService.ensure(userId);
        if (!aiService.isGloballyEnabled() || !Boolean.TRUE.equals(setting.getAiEnabled())) {
            return new AgentActionExecuteResponse("DISABLED", request.actionId(), "NONE", "AI 插件已关闭", Map.of());
        }

        Map<String, Object> actionPayload = request.payload() != null ? new LinkedHashMap<>(request.payload()) : new LinkedHashMap<>();
        Long mailItemId = toLong(actionPayload.get("mailItemId"));
        if (mailItemId != null) {
            requireOwnedItem(userId, mailItemId);
        }

        boolean autoWrite = Boolean.TRUE.equals(setting.getAgentAutoWriteEnabled());
        Map<String, Object> agentReq = new LinkedHashMap<>();
        agentReq.put("actionId", request.actionId());
        agentReq.put("userId", userId);
        agentReq.put("confirmed", request.confirmed());
        agentReq.put("type", request.type());
        agentReq.put("payload", actionPayload);
        agentReq.put("toolPolicy", Map.of("agentAutoWriteEnabled", autoWrite));
        agentReq.put("pluginConfig", Map.of("aiPluginEnabled", true));

        Map<String, Object> raw = aiService.executeAction(agentReq);
        String status = stringValue(raw.get("status"), "FAILED");
        if (!"DELEGATED".equals(status)) {
            return new AgentActionExecuteResponse(
                    status,
                    request.actionId(),
                    stringValue(raw.get("execution"), "NONE"),
                    stringValue(raw.get("message"), "操作未执行"),
                    raw
            );
        }

        Map<String, Object> opPayload = actionPayload;
        if (raw.get("backendOperation") instanceof Map<?, ?> op && op.get("payload") instanceof Map<?, ?> opPay) {
            opPayload = (Map<String, Object>) opPay;
        }
        executeBackendAction(userId, request.type(), opPayload);
        return new AgentActionExecuteResponse(
                "EXECUTED",
                request.actionId(),
                "COMPLETED",
                "已执行邮件操作",
                opPayload
        );
    }

    private void executeBackendAction(Long userId, String type, Map<String, Object> payload) {
        Long itemId = toLong(payload.get("mailItemId"));
        if (itemId == null) {
            itemId = toLong(payload.get("itemId"));
        }
        if (itemId == null) {
            throw new BusinessException(400, "缺少 mailItemId");
        }
        requireOwnedItem(userId, itemId);
        String priority = payload.get("priority") != null ? String.valueOf(payload.get("priority")) : null;
        Boolean read = payload.get("read") instanceof Boolean b ? b : Boolean.TRUE;
        String folder = payload.get("folder") != null ? String.valueOf(payload.get("folder")) : null;
        Long categoryId = toLong(payload.get("categoryId"));
        internalToolService.executeAction(new InternalMailActionRequest(
                userId,
                itemId,
                itemId,
                type.toUpperCase(Locale.ROOT),
                type.toUpperCase(Locale.ROOT),
                null,
                priority,
                read,
                folder,
                categoryId
        ));
    }

    private MailboxItem requireOwnedItem(Long userId, Long itemId) {
        MailboxItem item = mailboxItemMapper.selectById(itemId);
        if (item == null || !userId.equals(item.getUserId()) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮件条目不存在或无权访问");
        }
        return item;
    }

    private Long toLong(Object val) {
        if (val == null) return null;
        if (val instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(val));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String stringValue(Object val, String fallback) {
        return val == null ? fallback : String.valueOf(val);
    }
}
