package com.smartmail.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("user_setting")
public class UserSetting {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Boolean aiEnabled;
    private Boolean agentAutoWriteEnabled;
    private Boolean preSendCheckEnabled;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String llmProvider;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String llmBaseUrl;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String llmModel;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String llmApiKeyEncrypted;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Boolean getAiEnabled() { return aiEnabled; }
    public void setAiEnabled(Boolean aiEnabled) { this.aiEnabled = aiEnabled; }
    public Boolean getAgentAutoWriteEnabled() { return agentAutoWriteEnabled; }
    public void setAgentAutoWriteEnabled(Boolean agentAutoWriteEnabled) { this.agentAutoWriteEnabled = agentAutoWriteEnabled; }
    public Boolean getPreSendCheckEnabled() { return preSendCheckEnabled; }
    public void setPreSendCheckEnabled(Boolean preSendCheckEnabled) { this.preSendCheckEnabled = preSendCheckEnabled; }
    public String getLlmProvider() { return llmProvider; }
    public void setLlmProvider(String llmProvider) { this.llmProvider = llmProvider; }
    public String getLlmBaseUrl() { return llmBaseUrl; }
    public void setLlmBaseUrl(String llmBaseUrl) { this.llmBaseUrl = llmBaseUrl; }
    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }
    public String getLlmApiKeyEncrypted() { return llmApiKeyEncrypted; }
    public void setLlmApiKeyEncrypted(String llmApiKeyEncrypted) { this.llmApiKeyEncrypted = llmApiKeyEncrypted; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
