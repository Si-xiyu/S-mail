package com.smartmail.agentkey.dto;

/**
 * 一把 Key 在签发时显式声明的内置 Bot。仅用于归因展示；没有该对象表示「外部使用」。
 */
public record AgentKeyBotView(
        String botId,
        String name
) {
}
