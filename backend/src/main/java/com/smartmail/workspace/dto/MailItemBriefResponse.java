package com.smartmail.workspace.dto;

import java.time.LocalDateTime;
import java.util.List;

public record MailItemBriefResponse(
        Long itemId,
        Long mailId,
        String folder,
        String senderEmail,
        String subject,
        String summaryPreview,
        CategoryBrief category,
        String analysisStatus,
        Boolean read,
        Boolean starred,
        String priority,
        Boolean hasAttachment,
        LocalDateTime receivedAt,
        String riskLevel,
        List<CategoryBrief> categories,
        Long accountId,
        String accountEmail,
        String providerType,
        String syncStatus
) {
    public MailItemBriefResponse(
            Long itemId,
            Long mailId,
            String folder,
            String senderEmail,
            String subject,
            String summaryPreview,
            CategoryBrief category,
            String analysisStatus,
            Boolean read,
            Boolean starred,
            String priority,
            Boolean hasAttachment,
            LocalDateTime receivedAt
    ) {
        this(itemId, mailId, folder, senderEmail, subject, summaryPreview, category,
                analysisStatus, read, starred, priority, hasAttachment, receivedAt, "LOW",
                category != null && category.id() != null ? List.of(category) : List.of(),
                null, null, null, "SYNCED");
    }

    public MailItemBriefResponse(
            Long itemId,
            Long mailId,
            String folder,
            String senderEmail,
            String subject,
            String summaryPreview,
            CategoryBrief category,
            String analysisStatus,
            Boolean read,
            Boolean starred,
            String priority,
            Boolean hasAttachment,
            LocalDateTime receivedAt,
            String riskLevel,
            List<CategoryBrief> categories
    ) {
        this(itemId, mailId, folder, senderEmail, subject, summaryPreview, category,
                analysisStatus, read, starred, priority, hasAttachment, receivedAt, riskLevel, categories,
                null, null, null, "SYNCED");
    }

    public MailItemBriefResponse(
            Long itemId,
            Long mailId,
            String folder,
            String senderEmail,
            String subject,
            String summaryPreview,
            CategoryBrief category,
            String analysisStatus,
            Boolean read,
            Boolean starred,
            String priority,
            Boolean hasAttachment,
            LocalDateTime receivedAt,
            String riskLevel,
            List<CategoryBrief> categories,
            Long accountId,
            String accountEmail,
            String providerType
    ) {
        this(itemId, mailId, folder, senderEmail, subject, summaryPreview, category,
                analysisStatus, read, starred, priority, hasAttachment, receivedAt, riskLevel, categories,
                accountId, accountEmail, providerType, "SYNCED");
    }

    public record CategoryBrief(Long id, String name, String color) {}
}
