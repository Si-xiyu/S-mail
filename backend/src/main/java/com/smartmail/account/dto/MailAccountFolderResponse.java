package com.smartmail.account.dto;

import java.time.LocalDateTime;

public record MailAccountFolderResponse(
        Long id,
        String remoteFolderName,
        String localFolder,
        Long uidValidity,
        Long lastUid,
        int messageCount,
        int unreadCount,
        String syncStatus,
        LocalDateTime lastSyncedAt,
        String lastError
) {
}
