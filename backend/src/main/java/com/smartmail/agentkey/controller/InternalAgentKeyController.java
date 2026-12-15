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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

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
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @Valid @RequestBody VerifyAgentKeyRequest request,
            HttpServletRequest httpRequest
    ) {
        String resource = "key:" + keyService.prefixOf(request.key());
        if (!tokenMatches(token)) {
            auditService.record(null, null, null, null, "internal", "KEY_VERIFY", resource,
                    false, "INVALID_INTERNAL_TOKEN", httpRequest);
            throw new BusinessException(403, "无效 internal token");
        }
        AgentKeyVerification verification = keyService.verify(request.key());
        AgentKeyContext context = verification.context();
        String action = "KEY_VERIFY";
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
                context == null ? null : keyService.describe(context, verification.valid())
        ));
    }

    /**
     * Integration entry to revoke every Key of one mailbox. Used when a native mailbox
     * is permanently deleted or when an operator must invalidate an entire mailbox.
     */
    @PostMapping("/mailboxes/{mailboxType}/{mailboxId}/agent-keys/revoke-all")
    public ApiResponse<RevokeAgentKeysResponse> revokeAll(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @PathVariable String mailboxType,
            @PathVariable String mailboxId,
            @Valid @RequestBody(required = false) RevokeAgentKeysRequest request,
            HttpServletRequest httpRequest
    ) {
        String resource = "mailbox:" + mailboxType + ":" + mailboxId;
        if (!tokenMatches(token)) {
            auditService.record(null, null, mailboxType, null, "internal", "KEY_REVOKE_ALL",
                    resource, false, "INVALID_INTERNAL_TOKEN", httpRequest);
            throw new BusinessException(403, "无效 internal token");
        }
        long parsedMailboxId;
        try {
            parsedMailboxId = Long.parseLong(mailboxId);
        } catch (NumberFormatException ex) {
            auditService.record(null, null, mailboxType, null, "internal", "KEY_REVOKE_ALL",
                    resource, false, "INVALID_MAILBOX_REF", httpRequest);
            throw new BusinessException(400, "邮箱 ID 无效");
        }
        MailboxRef mailbox;
        try {
            mailbox = MailboxRef.of(mailboxType, parsedMailboxId);
        } catch (BusinessException ex) {
            auditService.record(null, null, mailboxType, parsedMailboxId, "internal", "KEY_REVOKE_ALL",
                    resource, false, "INVALID_MAILBOX_REF", httpRequest);
            throw ex;
        }
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "internal revoke all"
                : request.reason().trim();
        try {
            int revoked = keyService.revokeAllForMailbox(mailbox, reason);
            auditService.record(null, null, mailbox.type(), mailbox.id(), "internal",
                    "KEY_REVOKE_ALL", "mailbox:" + mailbox.resource(), true, reason, httpRequest);
            return ApiResponse.ok(new RevokeAgentKeysResponse(revoked));
        } catch (BusinessException ex) {
            auditService.record(null, null, mailbox.type(), mailbox.id(), "internal",
                    "KEY_REVOKE_ALL", "mailbox:" + mailbox.resource(), false, "REVOKE_ALL_FAILED", httpRequest);
            throw ex;
        }
    }

    private boolean tokenMatches(String token) {
        if (internalToken == null || internalToken.isBlank() || token == null || token.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                internalToken.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8)
        );
    }
}
