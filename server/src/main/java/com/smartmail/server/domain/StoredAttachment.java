package com.smartmail.server.domain;

public record StoredAttachment(
        String id,
        String messageId,
        String mailboxId,
        String filename,
        String contentType,
        long sizeBytes,
        String storagePath,
        boolean inline,
        String contentId) {
}
