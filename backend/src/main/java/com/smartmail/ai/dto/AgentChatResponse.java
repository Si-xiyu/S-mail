package com.smartmail.ai.dto;

import java.util.List;
import java.util.Map;

public record AgentChatResponse(
        String sessionId,
        String status,
        String answer,
        String mode,
        String provider,
        String model,
        String fallbackReason,
        List<Map<String, Object>> toolCalls,
        List<Map<String, Object>> pendingActions,
        // 本次对话落库所属的 Bot 会话 ID；未传 botSessionId 时由服务端新建。
        Long botSessionId
) {
    public AgentChatResponse(
            String sessionId,
            String status,
            String answer,
            String mode,
            String provider,
            String model,
            String fallbackReason,
            List<Map<String, Object>> toolCalls,
            List<Map<String, Object>> pendingActions
    ) {
        this(sessionId, status, answer, mode, provider, model, fallbackReason, toolCalls, pendingActions, null);
    }

    public AgentChatResponse(
            String sessionId,
            String status,
            String answer,
            List<Map<String, Object>> toolCalls,
            List<Map<String, Object>> pendingActions
    ) {
        this(sessionId, status, answer, "rules-fallback", null, null, null, toolCalls, pendingActions, null);
    }

    public AgentChatResponse(
            String sessionId,
            String status,
            String answer,
            List<Map<String, Object>> toolCalls,
            List<Map<String, Object>> pendingActions,
            Long botSessionId
    ) {
        this(sessionId, status, answer, "rules-fallback", null, null, null, toolCalls, pendingActions, botSessionId);
    }
}
