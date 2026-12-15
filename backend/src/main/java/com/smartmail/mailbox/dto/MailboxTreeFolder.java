package com.smartmail.mailbox.dto;

/**
 * One node in an account's mailbox tree. Standard folders always use the existing
 * INBOX/DRAFTS/SENT/TRASH/JUNK/ARCHIVE values; other folders keep their upstream key.
 */
public record MailboxTreeFolder(
        String key,
        String label,
        String kind,
        long count,
        long unreadCount
) {
}
