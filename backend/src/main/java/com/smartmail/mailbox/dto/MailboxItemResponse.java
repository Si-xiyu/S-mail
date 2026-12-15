package com.smartmail.mailbox.dto;

import com.smartmail.workspace.dto.MailItemBriefResponse;

import java.time.LocalDateTime;
import java.util.List;

public record MailboxItemResponse(
        Long itemId,
        Long mailId,
        String senderEmail,
        String subject,
        String preview,
        String folder,
        Boolean read,
        Boolean starred,
        String priority,
        Boolean hasAttachment,
        LocalDateTime receivedAt,
        List<MailItemBriefResponse.CategoryBrief> categories,
        Long accountId,
        String accountEmail
) {
}
