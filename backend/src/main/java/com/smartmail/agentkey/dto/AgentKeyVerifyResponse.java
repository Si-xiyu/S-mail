package com.smartmail.agentkey.dto;

/**
 * Approval-facing verification result. A revoked Key reports valid=false while still
 * returning its last known mailbox identity for operator diagnostics.
 */
public record AgentKeyVerifyResponse(boolean valid, String reason, AgentKeyResponse key) {
}
