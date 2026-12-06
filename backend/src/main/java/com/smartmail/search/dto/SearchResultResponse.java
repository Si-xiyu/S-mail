package com.smartmail.search.dto;

import java.time.LocalDateTime;

public record SearchResultResponse(
        Long itemId,
        Long mailId,
        String senderEmail,
        String subject,
        String snippet,
        String folder,
        Boolean read,
        Boolean starred,
        String priority,
        Boolean hasAttachment,
        LocalDateTime receivedAt,
        Long accountId,
        String accountEmail,
        String providerType
) {
    public SearchResultResponse(
            Long itemId,
            Long mailId,
            String senderEmail,
            String subject,
            String snippet,
            String folder,
            Boolean read,
            Boolean starred,
            String priority,
            Boolean hasAttachment,
            LocalDateTime receivedAt
    ) {
        this(itemId, mailId, senderEmail, subject, snippet, folder, read, starred,
                priority, hasAttachment, receivedAt, null, null, null);
    }
}
