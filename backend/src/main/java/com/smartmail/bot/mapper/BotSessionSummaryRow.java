package com.smartmail.bot.mapper;

import java.time.LocalDateTime;

/**
 * 会话列表的一次性投影：会话摘要字段 + 数据库取出的最后一条消息。
 */
public class BotSessionSummaryRow {

    private Long id;
    private String botId;
    private String title;
    private String kind;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime lastMessageAt;
    private String lastMessageRole;
    private String lastMessageContent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getBotId() { return botId; }
    public void setBotId(String botId) { this.botId = botId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public LocalDateTime getLastMessageAt() { return lastMessageAt; }
    public void setLastMessageAt(LocalDateTime lastMessageAt) { this.lastMessageAt = lastMessageAt; }

    public String getLastMessageRole() { return lastMessageRole; }
    public void setLastMessageRole(String lastMessageRole) { this.lastMessageRole = lastMessageRole; }

    public String getLastMessageContent() { return lastMessageContent; }
    public void setLastMessageContent(String lastMessageContent) { this.lastMessageContent = lastMessageContent; }
}
