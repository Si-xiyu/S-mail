package com.smartmail.agentkey.dto;

import jakarta.validation.constraints.Size;

public record RevokeAgentKeysRequest(@Size(max = 255) String reason) {
}
