package com.smartmail.internal.dto;

import java.time.LocalDateTime;
import java.util.List;

public record InternalMailSearchResponse(
        Long itemId,
        Long mailItemId,
        Long mailId,
        String folder,
        String senderEmail,
        String subject,
        String preview,
        String snippet,
        Double score,
        String source,
        String priority,
        Boolean read,
        Boolean starred,
        LocalDateTime receivedAt,
        Long accountId,
        String accountEmail,
        String providerType,
        String contentExcerpt,
        List<String> matchedTerms
) {
    public InternalMailSearchResponse(
            Long itemId,
            Long mailItemId,
            Long mailId,
            String folder,
            String senderEmail,
            String subject,
            String preview,
            String snippet,
            Double score,
            String source,
            String priority,
            Boolean read,
            Boolean starred,
            LocalDateTime receivedAt
    ) {
        this(itemId, mailItemId, mailId, folder, senderEmail, subject, preview, snippet,
                score, source, priority, read, starred, receivedAt, null, null, null, preview, List.of());
    }

    public InternalMailSearchResponse(
            Long itemId,
            Long mailItemId,
            Long mailId,
            String folder,
            String senderEmail,
            String subject,
            String preview,
            String snippet,
            Double score,
            String source,
            String priority,
            Boolean read,
            Boolean starred,
            LocalDateTime receivedAt,
            Long accountId
    ) {
        this(itemId, mailItemId, mailId, folder, senderEmail, subject, preview, snippet,
                score, source, priority, read, starred, receivedAt, accountId, null, null, preview, List.of());
    }
}
