package com.smartmail.provider.model;

import java.time.LocalDateTime;

public record SyncResult(
        String status,
        String nextCursor,
        int fetchedCount,
        String message,
        LocalDateTime syncedAt
) {
}
