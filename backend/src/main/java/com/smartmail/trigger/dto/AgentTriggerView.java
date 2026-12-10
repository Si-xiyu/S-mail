package com.smartmail.trigger.dto;

import java.time.LocalDateTime;

/**
 * 触发器的管理视图。webhookSecret 只在创建或轮换时返回一次，列表与更新响应中为 null。
 */
public record AgentTriggerView(
        Long id,
        String name,
        String triggerType,
        String targetType,
        String botId,
        String webhookUrl,
        String webhookSecret,
        boolean secretConfigured,
        String cronExpression,
        Long mailboxId,
        boolean enabled,
        LocalDateTime lastFiredAt,
        String lastStatus,
        String lastDetail,
        Long lastSessionId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
