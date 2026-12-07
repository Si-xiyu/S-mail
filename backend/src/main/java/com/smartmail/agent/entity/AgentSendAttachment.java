package com.smartmail.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 审批请求创建时固定下来的附件元数据。执行提交时按 pendingAttachmentId 取文件。
 */
@TableName("agent_send_attachment")
public class AgentSendAttachment {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String requestId;
    private Long pendingAttachmentId;
    private String originalName;
    private String mimeType;
    private Long fileSize;
    private String sha256;
    private String storagePath;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }

    public Long getPendingAttachmentId() { return pendingAttachmentId; }
    public void setPendingAttachmentId(Long pendingAttachmentId) { this.pendingAttachmentId = pendingAttachmentId; }

    public String getOriginalName() { return originalName; }
    public void setOriginalName(String originalName) { this.originalName = originalName; }

    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }

    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }

    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }

    public String getStoragePath() { return storagePath; }
    public void setStoragePath(String storagePath) { this.storagePath = storagePath; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
