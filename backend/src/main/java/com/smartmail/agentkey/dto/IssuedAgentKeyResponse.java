package com.smartmail.agentkey.dto;

/**
 * Raw Key is returned exactly once at issue time. Later listings only expose keyPrefix.
 */
public record IssuedAgentKeyResponse(String key, AgentKeyResponse agentKey) {
}
