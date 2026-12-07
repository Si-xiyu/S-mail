package com.smartmail.server.domain;

public record StoredMessage(
        String id,
        String mailboxId,
        String dedupeKey,
        String rfcMessageId,
        String fromAddress,
        String fromName,
        String toJson,
        String ccJson,
        String subject,
        long receivedAt,
        long sizeBytes,
        String rawPath,
        String textBody,
        String htmlBody,
        boolean hasAttachment,
        long createdAt) {
}
