package com.smartmail.nativemail;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Core 调 SMail Server 的配置。Server 由独立进程提供，Core 只通过内部 HTTP 契约访问。
 */
@Component
@ConfigurationProperties(prefix = "smartmail.native")
public class NativeServerProperties {
    private String baseUrl = "";
    private String token = "";
    private String domain = "";
    private int connectTimeoutMs = 3000;
    private int readTimeoutMs = 15000;
    private long maxRawBytes = 20L * 1024 * 1024;
    private long maxAttachmentBytes = 25L * 1024 * 1024;
    private int syncPageSize = 100;
    private int syncMaxPages = 10;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token == null ? "" : token.trim();
    }

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain == null ? "" : domain.trim().toLowerCase(Locale.ROOT);
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public long getMaxRawBytes() {
        return maxRawBytes;
    }

    public void setMaxRawBytes(long maxRawBytes) {
        this.maxRawBytes = maxRawBytes;
    }

    public long getMaxAttachmentBytes() {
        return maxAttachmentBytes;
    }

    public void setMaxAttachmentBytes(long maxAttachmentBytes) {
        this.maxAttachmentBytes = maxAttachmentBytes;
    }

    public int getSyncPageSize() {
        return syncPageSize;
    }

    public void setSyncPageSize(int syncPageSize) {
        this.syncPageSize = Math.min(Math.max(syncPageSize, 1), 100);
    }

    public int getSyncMaxPages() {
        return syncMaxPages;
    }

    public void setSyncMaxPages(int syncMaxPages) {
        this.syncMaxPages = Math.max(syncMaxPages, 1);
    }

    public boolean isConfigured() {
        return !baseUrl.isBlank() && !token.isBlank() && !domain.isBlank();
    }

    /** 去掉尾部斜杠，便于拼接契约路径。 */
    public String endpoint() {
        String value = baseUrl;
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }
}
