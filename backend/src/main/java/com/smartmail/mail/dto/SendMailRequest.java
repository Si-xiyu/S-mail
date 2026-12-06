package com.smartmail.mail.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record SendMailRequest(
        @NotEmpty List<String> to,
        List<String> cc,
        List<String> bcc,
        @NotBlank String subject,
        @NotBlank String contentText,
        String contentHtml,
        List<Long> pendingAttachmentIds,
        Long parentMailId,
        Long accountId
) {
    public SendMailRequest(
            List<String> to,
            List<String> cc,
            List<String> bcc,
            String subject,
            String contentText,
            String contentHtml,
            List<Long> pendingAttachmentIds,
            Long parentMailId
    ) {
        this(to, cc, bcc, subject, contentText, contentHtml, pendingAttachmentIds, parentMailId, null);
    }
}
