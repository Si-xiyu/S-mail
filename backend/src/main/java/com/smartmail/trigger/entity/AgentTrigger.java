package com.smartmail.trigger.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 一条触发器：把「收信」或「定时」事件转成内置 Bot 的一轮自动运行，或一个发往
 * 本地外部 Agent 的 Webhook。V1 每个触发器只有一个目标，避免隐式扇出。
 */
@TableName("agent_trigger")
public class AgentTrigger {

    public static final String TYPE_MAIL_RECEIVED = "MAIL_RECEIVED";
    public static final String TYPE_SCHEDULE = "SCHEDULE";
    public static final String TARGET_BOT = "BOT";
    public static final String TARGET_WEBHOOK = "WEBHOOK";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String name;
    private String triggerType;
    private String targetType;
    private String botId;
    private String webhookUrl;
    private String webhookSecret;
    private String cronExpression;
    private Long mailboxId;
    private Boolean enabled;
    private LocalDateTime lastFiredAt;
    private String lastStatus;
    private String lastDetail;
    private Long lastSessionId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType = triggerType; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public String getBotId() { return botId; }
    public void setBotId(String botId) { this.botId = botId; }

    public String getWebhookUrl() { return webhookUrl; }
    public void setWebhookUrl(String webhookUrl) { this.webhookUrl = webhookUrl; }

    public String getWebhookSecret() { return webhookSecret; }
    public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }

    public String getCronExpression() { return cronExpression; }
    public void setCronExpression(String cronExpression) { this.cronExpression = cronExpression; }

    public Long getMailboxId() { return mailboxId; }
    public void setMailboxId(Long mailboxId) { this.mailboxId = mailboxId; }

    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }

    public LocalDateTime getLastFiredAt() { return lastFiredAt; }
    public void setLastFiredAt(LocalDateTime lastFiredAt) { this.lastFiredAt = lastFiredAt; }

    public String getLastStatus() { return lastStatus; }
    public void setLastStatus(String lastStatus) { this.lastStatus = lastStatus; }

    public String getLastDetail() { return lastDetail; }
    public void setLastDetail(String lastDetail) { this.lastDetail = lastDetail; }

    public Long getLastSessionId() { return lastSessionId; }
    public void setLastSessionId(Long lastSessionId) { this.lastSessionId = lastSessionId; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
