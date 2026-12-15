package com.smartmail.ai.dto;

import java.util.Map;

public record AgentActionExecuteResponse(
        String status,
        String actionId,
        String execution,
        String message,
        Map<String, Object> details
) {
}
