package com.smartmail.bot.dto;

/**
 * 内置 Bot 的展示信息。id 是稳定标识，会话记录通过它归属到具体 Bot。
 */
public record BotSummary(String id, String name, String description) {
}
