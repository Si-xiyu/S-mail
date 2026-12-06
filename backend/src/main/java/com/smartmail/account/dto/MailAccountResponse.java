package com.smartmail.account.dto;

import com.smartmail.provider.ProviderCapabilities;

import java.time.LocalDateTime;

public record MailAccountResponse(
        Long id,
        String providerType,
        String providerAccountId,
        String emailAddress,
        String displayName,
        String status,
        String syncStatus,
        LocalDateTime lastSyncedAt,
        String lastError,
        boolean isDefault,
        long unreadCount,
        ProviderCapabilities capabilities,
        LocalDateTime createdAt
) {
}
