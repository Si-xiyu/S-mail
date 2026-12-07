package com.smartmail.agent.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record InternalCancelByMailboxRequest(
        @NotNull Long userId,
        @NotNull Long mailboxId,
        @Size(max = 500) String reason
) {
}
