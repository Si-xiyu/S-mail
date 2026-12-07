package com.smartmail.nativemail;

/**
 * Core→Server 调用失败。status=0 表示连接级失败（超时、拒绝连接），retryable 表示同一调用可安全重试。
 */
public class NativeServerException extends RuntimeException {
    private final int status;
    private final String code;
    private final boolean retryable;

    public NativeServerException(int status, String code, String message, boolean retryable) {
        super(message == null || message.isBlank() ? code : message);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
    }

    public NativeServerException(int status, String code, String message, boolean retryable, Throwable cause) {
        super(message == null || message.isBlank() ? code : message, cause);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public boolean hasStatus(int expected) {
        return status == expected;
    }
}
