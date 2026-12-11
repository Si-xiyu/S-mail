package com.smartmail.trigger;

import java.time.LocalDateTime;

/**
 * 触发引擎内部事件：收信（MAIL_RECEIVED）、定时（SCHEDULE）或手动测试（TEST）。
 * 邮件字段只在收信事件中有值；cron 只在定时事件中有值。
 */
public record AgentTriggerEvent(
        String type,
        Long userId,
        Long mailboxId,
        String mailboxAddress,
        Long itemId,
        Long mailId,
        String subject,
        String sender,
        String folder,
        LocalDateTime receivedAt,
        String cronExpression
) {

    public static AgentTriggerEvent mail(Long userId, Long mailboxId, String mailboxAddress,
                                         Long itemId, Long mailId, String subject, String sender,
                                         String folder, LocalDateTime receivedAt) {
        return new AgentTriggerEvent(AgentTriggerEventType.MAIL_RECEIVED, userId, mailboxId,
                mailboxAddress, itemId, mailId, subject, sender, folder, receivedAt, null);
    }

    public static AgentTriggerEvent schedule(Long userId, String cronExpression) {
        return new AgentTriggerEvent(AgentTriggerEventType.SCHEDULE, userId, null, null,
                null, null, null, null, null, LocalDateTime.now(), cronExpression);
    }

    public static AgentTriggerEvent test(Long userId) {
        return new AgentTriggerEvent("TEST", userId, null, null, null, null,
                "手动测试触发", "SMail Core", null, LocalDateTime.now(), null);
    }
}
