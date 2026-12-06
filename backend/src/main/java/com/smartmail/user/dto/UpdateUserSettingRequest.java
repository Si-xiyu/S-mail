package com.smartmail.user.dto;

public record UpdateUserSettingRequest(
        Boolean aiEnabled,
        Boolean agentAutoWriteEnabled,
        String llmProvider,
        String llmBaseUrl,
        String llmModel,
        String llmApiKey,
        Boolean clearApiKey,
        Boolean preSendCheckEnabled
) {
    public UpdateUserSettingRequest(Boolean aiEnabled, Boolean agentAutoWriteEnabled) {
        this(aiEnabled, agentAutoWriteEnabled, null, null, null, null, null, null);
    }

    public UpdateUserSettingRequest(
            Boolean aiEnabled,
            Boolean agentAutoWriteEnabled,
            String llmProvider,
            String llmBaseUrl,
            String llmModel,
            String llmApiKey,
            Boolean clearApiKey
    ) {
        this(aiEnabled, agentAutoWriteEnabled, llmProvider, llmBaseUrl, llmModel, llmApiKey, clearApiKey, null);
    }
}
