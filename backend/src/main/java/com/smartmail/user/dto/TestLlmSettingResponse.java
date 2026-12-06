package com.smartmail.user.dto;

public record TestLlmSettingResponse(
        boolean ok,
        String provider,
        String model,
        long latencyMs,
        String message
) {
}
