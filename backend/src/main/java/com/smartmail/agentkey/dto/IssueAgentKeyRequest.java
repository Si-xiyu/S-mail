package com.smartmail.agentkey.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 签发请求。{@code botId} 为空表示「外部使用」；绑定只用于归因显示，不改变权限。
 */
public record IssueAgentKeyRequest(
        @NotBlank @Size(max = 80) String name,
        Boolean readAllowed,
        String sendPolicy,
        String botId
) {
    public IssueAgentKeyRequest(String name, Boolean readAllowed, String sendPolicy) {
        this(name, readAllowed, sendPolicy, null);
    }

    public boolean readAllowedOrDefault() {
        return readAllowed == null || readAllowed;
    }
}
