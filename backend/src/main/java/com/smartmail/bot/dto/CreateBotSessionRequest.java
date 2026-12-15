package com.smartmail.bot.dto;

/**
 * 创建会话的可选参数。kind 缺省为 chat；run 本轮只保留字段，不产生数据。
 */
public record CreateBotSessionRequest(String title, String kind) {
}
