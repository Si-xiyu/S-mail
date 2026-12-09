package com.smartmail.bot.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/**
 * 会话中的一条消息。toolCalls 为 Python 返回的工具调用 JSON，可为空。
 */
public record BotMessageView(
        Long id,
        String role,
        String content,
        JsonNode toolCalls,
        LocalDateTime createdAt
) {
}
