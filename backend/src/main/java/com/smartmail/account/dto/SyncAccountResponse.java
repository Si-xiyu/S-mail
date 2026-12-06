package com.smartmail.account.dto;

import java.time.LocalDateTime;

public record SyncAccountResponse(
        Long accountId,
        String status,
        String syncStatus,
        int fetchedCount,
        String message,
        LocalDateTime syncedAt
) {
}
