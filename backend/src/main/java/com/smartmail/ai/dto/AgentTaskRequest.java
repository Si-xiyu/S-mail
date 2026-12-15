package com.smartmail.ai.dto;

import java.util.Map;

public record AgentTaskRequest(
        Long mailId,
        Long userId,
        String task,
        Map<String, Object> pluginConfig
) {
    public AgentTaskRequest(Long mailId, Long userId, String task) {
        this(mailId, userId, task, Map.of());
    }
}
