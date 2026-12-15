package com.smartmail.agentkey.service;

import com.smartmail.common.exception.BusinessException;

import java.util.Locale;

/**
 * Per-Key send rule. Read permission is independent from this rule.
 *
 * FORBIDDEN: Agent may never submit mail with this Key.
 * APPROVAL_REQUIRED: every message must be approved by the mailbox owner.
 * ALLOWED: the Agent may submit directly with the mailbox identity.
 */
public enum SendPolicy {
    FORBIDDEN,
    APPROVAL_REQUIRED,
    ALLOWED;

    public static SendPolicy parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return FORBIDDEN;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(400, "无效的发信权限: " + raw);
        }
    }

    public boolean canSendDirectly() {
        return this == ALLOWED;
    }

    public boolean requiresApproval() {
        return this == APPROVAL_REQUIRED;
    }
}
