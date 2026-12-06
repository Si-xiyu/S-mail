package com.smartmail.user.dto;

public record TestLlmSettingRequest(
        String llmProvider,
        String llmBaseUrl,
        String llmModel,
        String llmApiKey
) {
}
