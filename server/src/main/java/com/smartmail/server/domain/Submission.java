package com.smartmail.server.domain;

public record Submission(
        String id,
        String mailboxId,
        String idempotencyKey,
        String rfcMessageId,
        String envelopeFrom,
        String recipientsJson,
        String subject,
        String rawPath,
        String status,
        int attempts,
        String lastError,
        long nextAttemptAt,
        long createdAt,
        long updatedAt,
        Long deliveredAt) {
}
