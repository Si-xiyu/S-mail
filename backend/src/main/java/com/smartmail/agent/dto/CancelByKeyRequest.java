package com.smartmail.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CancelByKeyRequest(
        @NotBlank String keyId,
        @Size(max = 500) String reason
) {
}
