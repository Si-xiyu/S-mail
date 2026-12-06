package com.smartmail.user.dto;

public record UpdateUserSettingRequest(
        Boolean aiEnabled,
        Boolean agentAutoWriteEnabled,
        String llmProvider,
        String llmBaseUrl,
        String llmModel,
        String llmApiKey,
        Boolean clearApiKey
) {
    public UpdateUserSettingRequest(Boolean aiEnabled, Boolean agentAutoWriteEnabled) {
        this(aiEnabled, agentAutoWriteEnabled, null, null, null, null, null);
    }
}
