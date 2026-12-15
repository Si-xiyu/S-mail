package com.smartmail.agent.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CancelByMailboxRequest(
        @NotNull Long mailboxId,
        @Size(max = 500) String reason
) {
}
