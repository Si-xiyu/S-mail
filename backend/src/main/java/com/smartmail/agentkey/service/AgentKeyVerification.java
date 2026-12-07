package com.smartmail.agentkey.service;

/**
 * Result of Key verification. Invalid or revoked Keys keep the resolved context
 * when available so the approval flow and audit can explain the rejection.
 */
public record AgentKeyVerification(boolean valid, String reason, AgentKeyContext context) {

    public static AgentKeyVerification valid(AgentKeyContext context) {
        return new AgentKeyVerification(true, null, context);
    }

    public static AgentKeyVerification invalid(String reason, AgentKeyContext context) {
        return new AgentKeyVerification(false, reason, context);
    }
}
