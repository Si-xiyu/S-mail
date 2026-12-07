package com.smartmail.agent.dto;

import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.MailboxKind;
import com.smartmail.agent.key.SendPolicy;

public record AgentKeyValidationResponse(
        String keyId,
        long userId,
        Mailbox mailbox,
        String sendPolicy,
        Permissions permissions
) {
    public static AgentKeyValidationResponse from(AgentKeyPrincipal principal) {
        SendPolicy policy = principal.sendPolicy();
        boolean send = policy != SendPolicy.FORBIDDEN;
        return new AgentKeyValidationResponse(
                principal.keyId(),
                principal.userId(),
                new Mailbox(principal.mailboxKind().name(), principal.mailboxId(), principal.mailboxEmail()),
                policy.name(),
                new Permissions(send, policy == SendPolicy.DIRECT, policy == SendPolicy.APPROVAL_REQUIRED)
        );
    }

    public record Mailbox(String kind, long id, String email) {}

    public record Permissions(boolean send, boolean directSend, boolean approvalRequired) {}
}
