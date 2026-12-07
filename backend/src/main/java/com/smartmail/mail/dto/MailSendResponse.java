package com.smartmail.mail.dto;

import java.util.List;

public record MailSendResponse(Long mailId, String messageNo, MailDelivery delivery) {

    public MailSendResponse(Long mailId, String messageNo, List<String> delivered, List<String> failed) {
        this(mailId, messageNo, new MailDelivery(delivered, failed, List.of()));
    }

    public MailSendResponse(Long mailId, String messageNo, List<String> delivered, List<String> failed,
                            List<String> submitted) {
        this(mailId, messageNo, new MailDelivery(delivered, failed, submitted));
    }

    public record MailDelivery(List<String> delivered, List<String> failed, List<String> submitted) {}
}
