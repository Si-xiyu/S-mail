package com.smartmail.provider.model;

import java.util.List;

public record SendResult(
        Long mailId,
        String messageNo,
        String deliveryStatus,
        List<String> deliveredRecipients,
        List<String> failedRecipients
) {
}
