package com.smartmail.agent.dto;

import com.smartmail.agent.send.AgentSubmission;

import java.time.LocalDateTime;
import java.util.List;

public record AgentApprovalDetail(
        String requestId,
        long mailboxId,
        String mailboxKind,
        String mailboxEmail,
        String keyId,
        String sendPolicy,
        String status,
        AgentRecipients recipients,
        String subject,
        String contentText,
        String contentHtml,
        List<Attachment> attachments,
        AgentSubmission result,
        String errorMessage,
        String rejectReason,
        String cancelReason,
        int attempts,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime approvedAt,
        LocalDateTime rejectedAt,
        LocalDateTime cancelledAt,
        LocalDateTime submittingAt,
        LocalDateTime submittedAt,
        LocalDateTime completedAt
) {
    public record Attachment(
            Long id,
            String name,
            String mimeType,
            Long fileSize,
            String sha256,
            String downloadUrl
    ) {
    }
}
