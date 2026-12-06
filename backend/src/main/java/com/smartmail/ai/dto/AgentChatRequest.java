package com.smartmail.ai.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public record AgentChatRequest(
        String sessionId,
        String scope,
        @NotBlank(message = "消息不能为空")
        String message,
        Long mailItemId,
        Map<String, Object> context
) {
}
