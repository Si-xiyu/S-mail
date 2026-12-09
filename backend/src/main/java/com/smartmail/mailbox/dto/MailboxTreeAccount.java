package com.smartmail.mailbox.dto;

import java.util.List;

public record MailboxTreeAccount(
        Long accountId,
        String email,
        String provider,
        String displayName,
        long unreadCount,
        List<MailboxTreeFolder> folders
) {
}
