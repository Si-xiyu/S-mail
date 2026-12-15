package com.smartmail.bot.service;

import com.smartmail.bot.entity.BotSession;

/**
 * 一轮对话的落库结果。assistantPersisted=false 表示助手消息写入失败，
 * 用户轮次已保留，调用方应标记可重试。
 */
public record BotRoundPersistResult(BotSession session, boolean assistantPersisted) {
}
