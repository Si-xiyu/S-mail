package com.smartmail.agentkey.controller;

import com.smartmail.agentkey.dto.AgentKeyResponse;
import com.smartmail.agentkey.dto.IssueAgentKeyRequest;
import com.smartmail.agentkey.dto.IssuedAgentKeyResponse;
import com.smartmail.agentkey.dto.RevokeAgentKeysRequest;
import com.smartmail.agentkey.dto.RevokeAgentKeysResponse;
import com.smartmail.agentkey.service.AgentKeyService;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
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

    public AgentKeyController(AgentKeyService keyService) {
        this.keyService = keyService;
    }

    @PostMapping
    public ApiResponse<IssuedAgentKeyResponse> issue(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @Valid @RequestBody IssueAgentKeyRequest request
    ) {
        Long userId = UserContext.requireUserId();
        return ApiResponse.ok(keyService.issue(userId, MailboxRef.of(mailboxType, mailboxId), request));
    }

    @GetMapping
    public ApiResponse<List<AgentKeyResponse>> list(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId
    ) {
        Long userId = UserContext.requireUserId();
        return ApiResponse.ok(keyService.list(userId, MailboxRef.of(mailboxType, mailboxId)));
    }

    @DeleteMapping("/{keyId}")
    public ApiResponse<Void> revoke(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @PathVariable Long keyId
    ) {
        Long userId = UserContext.requireUserId();
        keyService.revoke(userId, MailboxRef.of(mailboxType, mailboxId), keyId, "owner revoked");
        return ApiResponse.ok();
    }

    @PostMapping("/revoke-all")
    public ApiResponse<RevokeAgentKeysResponse> revokeAll(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @Valid @RequestBody(required = false) RevokeAgentKeysRequest request
    ) {
        Long userId = UserContext.requireUserId();
        String reason = request == null ? "owner revoked all" : request.reason();
        int revoked = keyService.revokeAllForOwner(userId, MailboxRef.of(mailboxType, mailboxId), reason);
        return ApiResponse.ok(new RevokeAgentKeysResponse(revoked));
    }
}
