package com.smartmail.bot.dto;

import java.time.LocalDateTime;

/**
 * 会话列表条目：标题、类型、最后一条消息预览与时间。
 */
public record BotSessionSummary(
        Long id,
        String botId,
        String title,
        String kind,
        String preview,
        String lastMessageRole,
        LocalDateTime lastMessageAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
