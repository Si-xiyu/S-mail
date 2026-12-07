package com.smartmail.agentkey.controller;

import com.smartmail.agentkey.dto.AgentKeyResponse;
import com.smartmail.agentkey.dto.IssueAgentKeyRequest;
import com.smartmail.agentkey.dto.IssuedAgentKeyResponse;
import com.smartmail.agentkey.dto.RevokeAgentKeysRequest;
import com.smartmail.agentkey.dto.RevokeAgentKeysResponse;
import com.smartmail.agentkey.service.AgentAccessAuditService;
import com.smartmail.agentkey.service.AgentKeyService;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Workspace Key management. The owner issues, lists and revokes Keys for one mailbox
 * internal ID. Raw Key material is returned only by the issue call.
 */
@RestController
@RequestMapping("/api/v1/mailboxes/{mailboxType}/{mailboxId}/agent-keys")
public class AgentKeyController {

    private final AgentKeyService keyService;
    private final AgentAccessAuditService auditService;

    public AgentKeyController(AgentKeyService keyService, AgentAccessAuditService auditService) {
        this.keyService = keyService;
        this.auditService = auditService;
    }

    @PostMapping
    public ApiResponse<IssuedAgentKeyResponse> issue(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @Valid @RequestBody IssueAgentKeyRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        Long userId = UserContext.requireUserId();
        MailboxRef mailbox = MailboxRef.of(mailboxType, mailboxId);
        try {
            IssuedAgentKeyResponse issued = keyService.issue(userId, mailbox, request);
            httpResponse.setHeader("Cache-Control", "no-store");
            httpResponse.setHeader("Pragma", "no-cache");
            auditService.record(issued.agentKey().keyId(), userId, mailbox.type(), mailbox.id(),
                    "user:" + userId, "KEY_ISSUE", "key:" + issued.agentKey().keyPrefix(),
                    true, null, httpRequest);
            return ApiResponse.ok(issued);
        } catch (BusinessException ex) {
            auditService.record(null, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_ISSUE", "mailbox:" + mailbox.resource(), false, ex.getMessage(), httpRequest);
            throw ex;
        }
    }

    @GetMapping
    public ApiResponse<List<AgentKeyResponse>> list(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            HttpServletRequest httpRequest
    ) {
        Long userId = UserContext.requireUserId();
        MailboxRef mailbox = MailboxRef.of(mailboxType, mailboxId);
        try {
            List<AgentKeyResponse> keys = keyService.list(userId, mailbox);
            auditService.record(null, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_LIST", "mailbox:" + mailbox.resource(), true, null, httpRequest);
            return ApiResponse.ok(keys);
        } catch (BusinessException ex) {
            auditService.record(null, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_LIST", "mailbox:" + mailbox.resource(), false, ex.getMessage(), httpRequest);
            throw ex;
        }
    }

    @DeleteMapping("/{keyId}")
    public ApiResponse<Void> revoke(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @PathVariable Long keyId,
            HttpServletRequest httpRequest
    ) {
        Long userId = UserContext.requireUserId();
        MailboxRef mailbox = MailboxRef.of(mailboxType, mailboxId);
        try {
            keyService.revoke(userId, mailbox, keyId, "owner revoked");
            auditService.record(keyId, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_REVOKE", "key:" + keyId, true, null, httpRequest);
            return ApiResponse.ok();
        } catch (BusinessException ex) {
            auditService.record(keyId, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_REVOKE", "key:" + keyId, false, ex.getMessage(), httpRequest);
            throw ex;
        }
    }

    @PostMapping("/revoke-all")
    public ApiResponse<RevokeAgentKeysResponse> revokeAll(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @Valid @RequestBody(required = false) RevokeAgentKeysRequest request,
            HttpServletRequest httpRequest
    ) {
        Long userId = UserContext.requireUserId();
        MailboxRef mailbox = MailboxRef.of(mailboxType, mailboxId);
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "owner revoked all"
                : request.reason().trim();
        try {
            int revoked = keyService.revokeAllForOwner(userId, mailbox, reason);
            auditService.record(null, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_REVOKE_ALL", "mailbox:" + mailbox.resource(), true, reason, httpRequest);
            return ApiResponse.ok(new RevokeAgentKeysResponse(revoked));
        } catch (BusinessException ex) {
            auditService.record(null, userId, mailbox.type(), mailbox.id(), "user:" + userId,
                    "KEY_REVOKE_ALL", "mailbox:" + mailbox.resource(), false, ex.getMessage(), httpRequest);
            throw ex;
        }
    }
}
