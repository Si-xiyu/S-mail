package com.smartmail.agentkey.controller;

import com.smartmail.agentkey.dto.AgentKeyVerifyResponse;
import com.smartmail.agentkey.dto.RevokeAgentKeysRequest;
import com.smartmail.agentkey.dto.RevokeAgentKeysResponse;
import com.smartmail.agentkey.dto.VerifyAgentKeyRequest;
import com.smartmail.agentkey.service.AgentAccessAuditService;
import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.agentkey.service.AgentKeyService;
import com.smartmail.agentkey.service.AgentKeyVerification;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal integration interface for the approval flow and native mailbox lifecycle.
 * Callers authenticate with the deployment's internal token.
 */
@RestController
@RequestMapping("/internal/v1")
public class InternalAgentKeyController {

    private final AgentKeyService keyService;
    private final AgentAccessAuditService auditService;
    private final String internalToken;

    public InternalAgentKeyController(AgentKeyService keyService,
                                      AgentAccessAuditService auditService,
                                      @Value("${smartmail.internal-token}") String internalToken) {
        this.keyService = keyService;
        this.auditService = auditService;
        this.internalToken = internalToken;
    }

    /**
     * First-batch contract for the send-approval Agent: returns mailbox identity,
     * read permission, send policy and revocation state for a Key.
     */
    @PostMapping("/agent-keys/verify")
    public ApiResponse<AgentKeyVerifyResponse> verify(
            @RequestHeader("X-Internal-Token") String token,
            @Valid @RequestBody VerifyAgentKeyRequest request,
            HttpServletRequest httpRequest
    ) {
        verifyToken(token);
        AgentKeyVerification verification = keyService.verify(request.key());
        AgentKeyContext context = verification.context();
        String action = "KEY_VERIFY";
        String resource = "key:" + keyService.prefixOf(request.key());
        if (context != null) {
            auditService.record(context, action, resource, verification.valid(),
                    verification.reason(), httpRequest);
        } else {
            auditService.record(null, null, null, null,
                    "key:" + keyService.prefixOf(request.key()), action, resource,
                    verification.valid(), verification.reason(), httpRequest);
        }
        return ApiResponse.ok(new AgentKeyVerifyResponse(
                verification.valid(),
                verification.reason(),
                context == null ? null : keyService.describe(context)
        ));
    }

    /**
     * Integration entry to revoke every Key of one mailbox. Used when a native mailbox
     * is permanently deleted or when an operator must invalidate an entire mailbox.
     */
    @PostMapping("/mailboxes/{mailboxType}/{mailboxId}/agent-keys/revoke-all")
    public ApiResponse<RevokeAgentKeysResponse> revokeAll(
            @RequestHeader("X-Internal-Token") String token,
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @Valid @RequestBody(required = false) RevokeAgentKeysRequest request,
            HttpServletRequest httpRequest
    ) {
        verifyToken(token);
        MailboxRef mailbox = MailboxRef.of(mailboxType, mailboxId);
        String reason = request == null ? "internal revoke all" : request.reason();
        try {
            int revoked = keyService.revokeAllForMailbox(mailbox, reason);
            auditService.record(null, null, mailbox.type(), mailbox.id(), "internal",
                    "KEY_REVOKE_ALL", "mailbox:" + mailbox.resource(), true, null, httpRequest);
            return ApiResponse.ok(new RevokeAgentKeysResponse(revoked));
        } catch (BusinessException ex) {
            auditService.record(null, null, mailbox.type(), mailbox.id(), "internal",
                    "KEY_REVOKE_ALL", "mailbox:" + mailbox.resource(), false, ex.getMessage(), httpRequest);
            throw ex;
        }
    }

    private void verifyToken(String token) {
        if (!internalToken.equals(token)) {
            throw new BusinessException(403, "无效 internal token");
        }
    }
}
