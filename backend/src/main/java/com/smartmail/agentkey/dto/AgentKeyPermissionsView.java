package com.smartmail.agentkey.dto;

public record AgentKeyPermissionsView(
        boolean read,
        String sendPolicy,
        boolean canSendDirectly,
        boolean requiresApproval
) {
}
