package com.smartmail.trigger.dto;

/**
 * 创建或更新触发器的请求。更新时只处理非 null 字段；SECRET 留空表示沿用旧值。
 */
public record AgentTriggerRequest(
        String name,
        String triggerType,
        String targetType,
        String botId,
        String webhookUrl,
        String webhookSecret,
        String cronExpression,
        Long mailboxId,
        Boolean enabled
) {
}
