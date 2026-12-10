package com.smartmail.ai.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public record AgentChatRequest(
        String sessionId,
        String scope,
        @NotBlank(message = "消息不能为空")
        String message,
        Long mailItemId,
        Map<String, Object> context,
        // Bot 会话 ID。未传时由服务端新建会话；与 sessionId（Python 动作会话字符串）互不影响。
        Long botSessionId
) {
    public AgentChatRequest(
            String sessionId,
            String scope,
            String message,
            Long mailItemId,
            Map<String, Object> context
    ) {
        this(sessionId, scope, message, mailItemId, context, null);
    }
}
