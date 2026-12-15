package com.smartmail.agentkey.dto;

import java.time.LocalDateTime;

public record AgentKeyResponse(
        Long keyId,
        String keyPrefix,
        String name,
        AgentMailboxView mailbox,
        AgentKeyPermissionsView permissions,
        String status,
        LocalDateTime createdAt,
        LocalDateTime lastUsedAt,
        LocalDateTime revokedAt,
        String revokedReason,
        AgentKeyBotView bot
) {
}
