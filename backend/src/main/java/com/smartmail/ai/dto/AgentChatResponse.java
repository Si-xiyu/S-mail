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
        List<Map<String, Object>> pendingActions
) {
    public AgentChatResponse(
            String sessionId,
            String status,
            String answer,
            List<Map<String, Object>> toolCalls,
            List<Map<String, Object>> pendingActions
    ) {
        this(sessionId, status, answer, "rules-fallback", null, null, null, toolCalls, pendingActions);
    }
}
