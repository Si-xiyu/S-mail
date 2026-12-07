package com.smartmail.ai.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.dto.AgentActionExecuteRequest;
import com.smartmail.ai.dto.AgentActionExecuteResponse;
import com.smartmail.ai.dto.AgentChatRequest;
import com.smartmail.ai.dto.AgentChatResponse;
import com.smartmail.ai.dto.AgentHealthResponse;
import com.smartmail.ai.entity.AgentPendingAction;
import com.smartmail.ai.mapper.AgentPendingActionMapper;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.internal.dto.InternalMailActionRequest;
import com.smartmail.internal.service.InternalToolService;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AgentFacadeService {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Set<String> LOW_RISK_ACTIONS = Set.of(
            "MARK_READ", "MARK_UNREAD", "SET_READ", "STAR", "UNSTAR", "SET_PRIORITY", "SET_CATEGORY"
    );
    private static final Set<String> HIGH_RISK_ACTIONS = Set.of("DELETE_PERMANENT", "SEND_MAIL");
    private static final int PENDING_ACTION_TTL_MINUTES = 15;

    private final AiService aiService;
    private final UserSettingService userSettingService;
    private final MailboxItemMapper mailboxItemMapper;
    private final MailCategoryMapper categoryMapper;
    private final InternalToolService internalToolService;
    private final AgentPendingActionMapper pendingActionMapper;
    private final MailAccountMapper mailAccountMapper;
    private final boolean llmEnabled;

    public AgentFacadeService(
            AiService aiService,
            UserSettingService userSettingService,
            MailboxItemMapper mailboxItemMapper,
            MailCategoryMapper categoryMapper,
            InternalToolService internalToolService,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this(aiService, userSettingService, mailboxItemMapper, categoryMapper, internalToolService,
                null, null, llmEnabled);
    }

    @Autowired
    public AgentFacadeService(
            AiService aiService,
            UserSettingService userSettingService,
            MailboxItemMapper mailboxItemMapper,
            MailCategoryMapper categoryMapper,
            InternalToolService internalToolService,
            AgentPendingActionMapper pendingActionMapper,
            MailAccountMapper mailAccountMapper,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this.aiService = aiService;
        this.userSettingService = userSettingService;
        this.mailboxItemMapper = mailboxItemMapper;
        this.categoryMapper = categoryMapper;
        this.internalToolService = internalToolService;
        this.pendingActionMapper = pendingActionMapper;
        this.mailAccountMapper = mailAccountMapper;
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
        if (!aiService.isGloballyEnabled() || !Boolean.TRUE.equals(setting.getAiEnabled())) {
            return new AgentChatResponse(
                    sessionId,
                    "DISABLED",
                    "AI 插件当前已关闭，基础邮件模式仍可正常使用。",
                    List.of(),
                    List.of()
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

        if (mailAccountMapper != null) {
            List<Map<String, Object>> userAccounts = mailAccountMapper.listByUser(userId).stream()
                    .map(acc -> {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("accountId", acc.getId());
                        row.put("emailAddress", acc.getEmailAddress());
                        row.put("displayName", acc.getDisplayName());
                        row.put("providerType", acc.getProviderType());
                        row.put("status", acc.getStatus());
                        return row;
                    })
                    .toList();
            context.put("userAccounts", userAccounts);
        }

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

        if (!pendingActions.isEmpty()) {
            List<Map<String, Object>> processedActions = new ArrayList<>();
            boolean anyAutoExecuted = false;
            for (Map<String, Object> action : pendingActions) {
                Map<String, Object> mutable = new LinkedHashMap<>(action);
                String type = stringValue(mutable.get("type"), "").trim().toUpperCase(Locale.ROOT);
                String riskLevel = classifyRisk(type);
                mutable.put("riskLevel", riskLevel);

                Map<String, Object> actionPayload = mutable.get("payload") instanceof Map<?, ?> map
                        ? new LinkedHashMap<>((Map<String, Object>) map)
                        : new LinkedHashMap<>();

                AgentPendingAction persisted = null;
                if (pendingActionMapper != null && !type.isBlank()) {
                    persisted = persistPendingAction(userId, type, riskLevel, actionPayload);
                    mutable.put("actionId", persisted.getActionId());
                    mutable.put("accountId", persisted.getAccountId());
                    mutable.put("expiresAt", persisted.getExpiresAt().toString());
                }

                if (autoWrite && !"HIGH".equals(riskLevel)) {
                    try {
                        if (persisted != null) {
                            int updated = pendingActionMapper.markExecutedIfPending(
                                    persisted.getActionId(), userId, LocalDateTime.now());
                            if (updated != 1) {
                                mutable.put("status", "REJECTED");
                                mutable.put("error", "重复或无效的待执行动作");
                                processedActions.add(mutable);
                                continue;
                            }
                        }
                        executeBackendAction(userId, type, actionPayload);
                        mutable.put("status", "EXECUTED");
                        mutable.put("execution", "COMPLETED");
                        anyAutoExecuted = true;
                    } catch (Exception ex) {
                        if (persisted != null) {
                            pendingActionMapper.markStatus(persisted.getActionId(), userId, "FAILED");
                        }
                        mutable.put("status", "FAILED");
                        mutable.put("error", ex.getMessage());
                    }
                }
                processedActions.add(mutable);
            }
            pendingActions = processedActions;
            if (anyAutoExecuted) {
                answer = answer + "（已根据“自动执行写操作”设置自动完成低/中风险操作）";
            }
        }

        return new AgentChatResponse(sessionId, status, answer, mode, provider, model, fallbackReason, toolCalls, pendingActions);
    }

    @SuppressWarnings("unchecked")
    public AgentActionExecuteResponse executeAction(AgentActionExecuteRequest request) {
        Long userId = UserContext.requireUserId();
        UserSetting setting = userSettingService.ensure(userId);
        if (!aiService.isGloballyEnabled() || !Boolean.TRUE.equals(setting.getAiEnabled())) {
            return new AgentActionExecuteResponse("DISABLED", request.actionId(), "NONE", "AI 插件已关闭", Map.of());
        }

        if (pendingActionMapper != null) {
            return executePersistedPendingAction(userId, setting, request);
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

    private AgentActionExecuteResponse executePersistedPendingAction(
            Long userId,
            UserSetting setting,
            AgentActionExecuteRequest request
    ) {
        if (!request.confirmed()) {
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "高/中风险操作需要用户明确点击确认后才能执行",
                    Map.of()
            );
        }

        AgentPendingAction record = pendingActionMapper.findByActionIdAndUser(request.actionId(), userId);
        if (record == null) {
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "待确认操作不存在或无权执行",
                    Map.of()
            );
        }
        if ("EXECUTED".equals(record.getStatus())) {
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "该操作已执行，已拦截重复提交",
                    Map.of()
            );
        }
        if (!"PENDING".equals(record.getStatus())) {
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "操作状态不允许执行: " + record.getStatus(),
                    Map.of()
            );
        }
        LocalDateTime now = LocalDateTime.now();
        if (record.getExpiresAt() != null && record.getExpiresAt().isBefore(now)) {
            pendingActionMapper.markStatus(record.getActionId(), userId, "EXPIRED");
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "待确认操作已过期，请重新向助手发起指令",
                    Map.of()
            );
        }

        String requestedType = request.type() == null ? "" : request.type().trim().toUpperCase(Locale.ROOT);
        if (!record.getActionType().equals(requestedType)) {
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "操作类型与服务端记录不一致",
                    Map.of()
            );
        }

        Map<String, Object> serverPayload = parsePayloadJson(record.getPayloadJson());
        Long mailItemId = toLong(serverPayload.get("mailItemId"));
        if (mailItemId != null) {
            requireOwnedItem(userId, mailItemId);
        }

        boolean autoWrite = Boolean.TRUE.equals(setting.getAgentAutoWriteEnabled());
        Map<String, Object> agentReq = new LinkedHashMap<>();
        agentReq.put("actionId", record.getActionId());
        agentReq.put("userId", userId);
        agentReq.put("confirmed", true);
        agentReq.put("type", record.getActionType());
        agentReq.put("payload", serverPayload);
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

        int claimed = pendingActionMapper.markExecutedIfPending(record.getActionId(), userId, now);
        if (claimed != 1) {
            return new AgentActionExecuteResponse(
                    "REJECTED",
                    request.actionId(),
                    "NONE",
                    "该操作已被并发执行或状态已变更",
                    Map.of()
            );
        }
        try {
            executeBackendAction(userId, record.getActionType(), serverPayload);
        } catch (RuntimeException ex) {
            pendingActionMapper.markStatus(record.getActionId(), userId, "FAILED");
            throw ex;
        }
        return new AgentActionExecuteResponse(
                "EXECUTED",
                request.actionId(),
                "COMPLETED",
                "已安全核验并执行邮件操作",
                serverPayload
        );
    }

    private AgentPendingAction persistPendingAction(
            Long userId,
            String actionType,
            String riskLevel,
            Map<String, Object> payload
    ) {
        Long itemId = toLong(payload.get("mailItemId"));
        if (itemId == null) {
            itemId = toLong(payload.get("itemId"));
        }
        Long accountId = null;
        if (itemId != null) {
            MailboxItem owned = requireOwnedItem(userId, itemId);
            accountId = owned.getAccountId();
            payload.put("mailItemId", itemId);
            if (accountId != null) {
                payload.put("accountId", accountId);
            }
        }
        String canonicalJson = serializeCanonical(payload);
        String hash = sha256Hex(actionType + ":" + userId + ":" + canonicalJson);
        LocalDateTime now = LocalDateTime.now();

        AgentPendingAction entity = new AgentPendingAction();
        entity.setActionId("act_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        entity.setUserId(userId);
        entity.setAccountId(accountId);
        entity.setMailItemId(itemId);
        entity.setActionType(actionType);
        entity.setRiskLevel(riskLevel);
        entity.setPayloadJson(canonicalJson);
        entity.setPayloadHash(hash);
        entity.setStatus("PENDING");
        entity.setExpiresAt(now.plusMinutes(PENDING_ACTION_TTL_MINUTES));
        entity.setCreatedAt(now);
        pendingActionMapper.insert(entity);
        return entity;
    }

    private String classifyRisk(String actionType) {
        if (HIGH_RISK_ACTIONS.contains(actionType)) {
            return "HIGH";
        }
        if (LOW_RISK_ACTIONS.contains(actionType)) {
            return "LOW";
        }
        return "MEDIUM";
    }

    private String serializeCanonical(Map<String, Object> payload) {
        try {
            return OBJECT_MAPPER.writeValueAsString(payload);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private Map<String, Object> parsePayloadJson(String json) {
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception ex) {
            throw new BusinessException(400, "服务端操作载荷解析失败");
        }
    }

    private String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            return "";
        }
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
