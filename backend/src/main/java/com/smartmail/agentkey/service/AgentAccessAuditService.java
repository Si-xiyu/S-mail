package com.smartmail.agentkey.service;

import com.smartmail.agentkey.entity.AgentAccessAudit;
import com.smartmail.agentkey.mapper.AgentAccessAuditMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Records who called, what was requested and whether it was allowed. Audit failures
 * never turn a successful read into a failure; they are logged for operators.
 */
@Service
public class AgentAccessAuditService {

    private static final Logger log = LoggerFactory.getLogger(AgentAccessAuditService.class);
    private static final int RESOURCE_MAX = 255;
    private static final int REASON_MAX = 255;
    private static final int PRINCIPAL_MAX = 120;

    private final AgentAccessAuditMapper mapper;

    public AgentAccessAuditService(AgentAccessAuditMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long keyId,
                       Long userId,
                       String mailboxType,
                       Long mailboxId,
                       String principal,
                       String action,
                       String resource,
                       boolean allowed,
                       String reason,
                       HttpServletRequest request) {
        AgentAccessAudit audit = new AgentAccessAudit();
        audit.setKeyId(keyId);
        audit.setUserId(userId);
        audit.setMailboxType(mailboxType);
        audit.setMailboxId(mailboxId);
        audit.setPrincipal(cap(principal, PRINCIPAL_MAX));
        audit.setAction(cap(action, 48));
        audit.setResource(cap(resource, RESOURCE_MAX));
        audit.setDecision(allowed ? "ALLOW" : "DENY");
        audit.setReason(cap(reason, REASON_MAX));
        if (request != null) {
            audit.setClientIp(cap(request.getRemoteAddr(), 64));
            audit.setUserAgent(cap(request.getHeader("User-Agent"), 255));
        }
        audit.setCreatedAt(LocalDateTime.now());
        try {
            mapper.insert(audit);
        } catch (RuntimeException ex) {
            log.warn("Agent access audit write failed: action={}, decision={}, reason={}",
                    action, audit.getDecision(), reason);
        }
    }

    public void record(AgentKeyContext context, String action, String resource, boolean allowed, String reason,
                       HttpServletRequest request) {
        record(context, context == null ? null : context.mailbox(), action, resource, allowed, reason, request);
    }

    /**
     * Records the requested mailbox separately from the Key's own mailbox so a denied
     * cross-mailbox attempt is visible under the resource the caller tried to read.
     */
    public void record(AgentKeyContext context, MailboxRef target, String action, String resource,
                       boolean allowed, String reason, HttpServletRequest request) {
        record(
                context == null ? null : context.keyId(),
                context == null ? null : context.userId(),
                target == null ? null : target.type(),
                target == null ? null : target.id(),
                context == null ? "anonymous" : principal(context),
                action,
                resource,
                allowed,
                reason,
                request
        );
    }

    public static String principal(AgentKeyContext context) {
        return "key:" + context.keyPrefix() + "/" + context.name();
    }

    private String cap(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
