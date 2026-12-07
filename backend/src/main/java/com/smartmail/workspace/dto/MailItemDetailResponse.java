package com.smartmail.workspace.dto;

import com.smartmail.attachment.dto.AttachmentResponse;

import java.time.LocalDateTime;
import java.util.List;

public record MailItemDetailResponse(
        Long itemId,
        Long mailId,
        String folder,
        String senderEmail,
        List<String> recipients,
        String subject,
        String contentText,
        String contentHtml,
        Boolean read,
        Boolean starred,
        String priority,
        AnalysisSummary analysis,
        List<AttachmentResponse> attachments,
        AgentAvailability agent,
        LocalDateTime sentAt,
        Long accountId,
        String accountEmail,
        String providerType,
        String syncStatus
) {
    public MailItemDetailResponse(
            Long itemId,
            Long mailId,
            String folder,
            String senderEmail,
            List<String> recipients,
            String subject,
            String contentText,
            String contentHtml,
            Boolean read,
            Boolean starred,
            String priority,
            AnalysisSummary analysis,
            List<AttachmentResponse> attachments,
            AgentAvailability agent,
            LocalDateTime sentAt
    ) {
        this(itemId, mailId, folder, senderEmail, recipients, subject, contentText, contentHtml,
                read, starred, priority, analysis, attachments, agent, sentAt, null, null, null, "SYNCED");
    }

    public MailItemDetailResponse(
            Long itemId,
            Long mailId,
            String folder,
            String senderEmail,
            List<String> recipients,
            String subject,
            String contentText,
            String contentHtml,
            Boolean read,
            Boolean starred,
            String priority,
            AnalysisSummary analysis,
            List<AttachmentResponse> attachments,
            AgentAvailability agent,
            LocalDateTime sentAt,
            Long accountId,
            String accountEmail,
            String providerType
    ) {
        this(itemId, mailId, folder, senderEmail, recipients, subject, contentText, contentHtml,
                read, starred, priority, analysis, attachments, agent, sentAt, accountId, accountEmail, providerType, "SYNCED");
    }
    public record AnalysisSummary(
            String status,
            List<String> summary,
            MailItemBriefResponse.CategoryBrief category,
            List<MailItemBriefResponse.CategoryBrief> categories,
            Boolean junk,
            String riskLevel,
            List<String> riskHints,
            Integer priorityScore,
            String mode,
            String provider,
            String model,
            String fallbackReason
    ) {
        public AnalysisSummary(
                String status,
                List<String> summary,
                MailItemBriefResponse.CategoryBrief category,
                List<MailItemBriefResponse.CategoryBrief> categories,
                Boolean junk,
                String riskLevel,
                List<String> riskHints,
                Integer priorityScore
        ) {
            this(status, summary, category, categories, junk, riskLevel, riskHints, priorityScore, null, null, null, null);
        }
    }

    public record AgentAvailability(boolean currentMailAgentAvailable) {}
}
