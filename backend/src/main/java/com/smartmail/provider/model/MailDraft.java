package com.smartmail.provider.model;

import java.util.List;

public record MailDraft(
        List<String> to,
        List<String> cc,
        List<String> bcc,
        String subject,
        String contentText,
        String contentHtml,
        List<Long> pendingAttachmentIds,
        Long parentMailId
) {
}
