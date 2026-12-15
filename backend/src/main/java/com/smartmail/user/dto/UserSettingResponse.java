package com.smartmail.user.dto;

public record UserSettingResponse(
        Boolean aiEnabled,
        Boolean agentAutoWriteEnabled,
        String llmProvider,
        String llmBaseUrl,
        String llmModel,
        Boolean hasApiKey,
        String apiKeyMasked,
        Boolean preSendCheckEnabled
) {
    public UserSettingResponse(Boolean aiEnabled, Boolean agentAutoWriteEnabled) {
        this(aiEnabled, agentAutoWriteEnabled, null, null, null, false, null, true);
    }

    public UserSettingResponse(
            Boolean aiEnabled,
            Boolean agentAutoWriteEnabled,
            String llmProvider,
            String llmBaseUrl,
            String llmModel,
            Boolean hasApiKey,
            String apiKeyMasked
    ) {
        this(aiEnabled, agentAutoWriteEnabled, llmProvider, llmBaseUrl, llmModel, hasApiKey, apiKeyMasked, true);
    }
}
