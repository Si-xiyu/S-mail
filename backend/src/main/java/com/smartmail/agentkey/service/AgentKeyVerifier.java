package com.smartmail.agentkey.service;

/**
 * Stable contract for the approval flow (A04) and external Agents. Implementations
 * resolve the raw Key to mailbox identity, read permission, send policy and status.
 */
public interface AgentKeyVerifier {

    AgentKeyVerification verify(String rawKey);
}
