package com.smartmail.agentkey.service;

import java.time.LocalDateTime;

/**
 * Authenticated Key view shared by the REST filter, read API and the approval
 * verifier. It never contains the Key hash or raw Key.
 */
public record AgentKeyContext(
        Long keyId,
        Long userId,
        String name,
        String keyPrefix,
        MailboxRef mailbox,
        String mailboxAddress,
        String mailboxProvider,
        boolean readAllowed,
        SendPolicy sendPolicy,
        String status,
        LocalDateTime createdAt,
        LocalDateTime lastUsedAt,
        LocalDateTime revokedAt,
        String revokedReason
) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    public boolean canRead() {
        return active() && readAllowed;
    }

    public boolean canSendDirectly() {
        return active() && sendPolicy.canSendDirectly();
    }

    public boolean requiresApproval() {
        return active() && sendPolicy.requiresApproval();
    }
}
