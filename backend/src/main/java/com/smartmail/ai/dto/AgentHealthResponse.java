package com.smartmail.ai.dto;

import java.util.Map;

public record AgentHealthResponse(
        boolean globalEnabled,
        boolean userAiEnabled,
        boolean agentAutoWriteEnabled,
        boolean reachable,
        String status,
        String pluginVersion,
        String provider,
        String model,
        boolean llmConfigured,
        Map<String, Object> capabilities,
        Map<String, Object> llmUsage
) {
    public AgentHealthResponse(
            boolean globalEnabled,
            boolean userAiEnabled,
            boolean agentAutoWriteEnabled,
            boolean reachable,
            String status,
            String pluginVersion,
            String provider,
            String model,
            Map<String, Object> capabilities,
            Map<String, Object> llmUsage
    ) {
        this(
                globalEnabled,
                userAiEnabled,
                agentAutoWriteEnabled,
                reachable,
                status,
                pluginVersion,
                provider,
                model,
                false,
                capabilities,
                llmUsage
        );
    }
}
