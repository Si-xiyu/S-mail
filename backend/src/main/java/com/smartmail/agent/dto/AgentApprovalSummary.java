package com.smartmail.agent.dto;

import java.time.LocalDateTime;

public record AgentApprovalSummary(
        String requestId,
        long mailboxId,
        String mailboxEmail,
        String keyId,
        String subject,
        AgentRecipients recipients,
        String status,
        int attachmentCount,
        int attempts,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime submittedAt
) {
}
