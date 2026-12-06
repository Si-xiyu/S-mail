package com.smartmail.provider.model;

import java.time.LocalDateTime;
import java.util.List;

public record MessagePage(
        List<SummaryItem> items,
        long total,
        int page,
        int pageSize
) {
    public record SummaryItem(
            Long itemId,
            Long mailId,
            String providerMessageId,
            String senderEmail,
            String subject,
            String folder,
            boolean read,
            boolean starred,
            LocalDateTime receivedAt
    ) {
    }
}
