package com.smartmail.agentkey.dto;

import jakarta.validation.constraints.NotBlank;

public record VerifyAgentKeyRequest(@NotBlank String key) {
    @Override
    public String toString() {
        return "VerifyAgentKeyRequest[key=***]";
    }
}
