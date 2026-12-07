package com.smartmail.agentkey.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record IssueAgentKeyRequest(
        @NotBlank @Size(max = 80) String name,
        Boolean readAllowed,
        String sendPolicy
) {
    public boolean readAllowedOrDefault() {
        return readAllowed == null || readAllowed;
    }
}
