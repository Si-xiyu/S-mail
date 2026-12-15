package com.smartmail.ai.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public record AgentActionExecuteRequest(
        @NotBlank(message = "actionId 不能为空")
        String actionId,
        boolean confirmed,
        @NotBlank(message = "type 不能为空")
        String type,
        Map<String, Object> payload
) {
}
