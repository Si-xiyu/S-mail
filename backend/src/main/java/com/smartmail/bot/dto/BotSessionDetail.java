package com.smartmail.bot.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话详情与按时间正序排列的消息列表。
 */
public record BotSessionDetail(
        Long id,
        String botId,
        String title,
        String kind,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime lastMessageAt,
        List<BotMessageView> messages
) {
}
