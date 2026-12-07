package com.smartmail.account.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("mail_account_folder")
public class MailAccountFolder {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long accountId;
    private Long userId;
    private String remoteFolderName;
    private String localFolder;
    private Long uidValidity;
    private Long lastUid;
    private Integer messageCount;
    private Integer unreadCount;
    private String syncStatus;
    private LocalDateTime lastSyncedAt;
    private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getRemoteFolderName() { return remoteFolderName; }
    public void setRemoteFolderName(String remoteFolderName) { this.remoteFolderName = remoteFolderName; }
    public String getLocalFolder() { return localFolder; }
    public void setLocalFolder(String localFolder) { this.localFolder = localFolder; }
    public Long getUidValidity() { return uidValidity; }
    public void setUidValidity(Long uidValidity) { this.uidValidity = uidValidity; }
    public Long getLastUid() { return lastUid; }
    public void setLastUid(Long lastUid) { this.lastUid = lastUid; }
    public Integer getMessageCount() { return messageCount; }
    public void setMessageCount(Integer messageCount) { this.messageCount = messageCount; }
    public Integer getUnreadCount() { return unreadCount; }
    public void setUnreadCount(Integer unreadCount) { this.unreadCount = unreadCount; }
    public String getSyncStatus() { return syncStatus; }
    public void setSyncStatus(String syncStatus) { this.syncStatus = syncStatus; }
    public LocalDateTime getLastSyncedAt() { return lastSyncedAt; }
    public void setLastSyncedAt(LocalDateTime lastSyncedAt) { this.lastSyncedAt = lastSyncedAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
