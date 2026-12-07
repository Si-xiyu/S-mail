package com.smartmail.agentkey.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agentkey.service.AgentAccessAuditService;
import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.agentkey.service.AgentKeyService;
import com.smartmail.agentkey.service.AgentKeyVerification;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Authenticates external Agent calls under /api/v1/agent with a mailbox-scoped Key.
 * Accepts X-SMail-Key or Authorization: Bearer smk_... . Invalid and revoked Keys are
 * audited and rejected before any mailbox data is read.
 */
@Component
@ConditionalOnProperty(name = "smartmail.agentkey.filter.enabled", havingValue = "true", matchIfMissing = true)
public class AgentKeyAuthFilter extends OncePerRequestFilter {

    private static final String AGENT_PATH_PREFIX = "/api/v1/agent";
    private static final String KEY_PREFIX = "smk_";

    private final AgentKeyService keyService;
    private final AgentAccessAuditService auditService;
    private final ObjectMapper objectMapper;

    public AgentKeyAuthFilter(AgentKeyService keyService,
                              AgentAccessAuditService auditService,
                              ObjectMapper objectMapper) {
        this.keyService = keyService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null || !(path.equals(AGENT_PATH_PREFIX) || path.startsWith(AGENT_PATH_PREFIX + "/"))) {
            return true;
        }
        // A04 的审批管理由工作台登录态操作，不使用 Agent Key；只对其余 /agent/** 做 Key 校验。
        return path.equals(AGENT_PATH_PREFIX + "/approvals")
                || path.startsWith(AGENT_PATH_PREFIX + "/approvals/");
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String rawKey = extractRawKey(request);
        if (rawKey == null || rawKey.isBlank()) {
            auditMissing(request);
            reject(response, "缺少 Agent Key");
            return;
        }

        AgentKeyVerification verification = keyService.verify(rawKey);
        if (!verification.valid()) {
            AgentKeyContext context = verification.context();
            if (context != null) {
                auditService.record(context, "AUTHENTICATE", request.getRequestURI(), false,
                        verification.reason(), request);
            } else {
                auditService.record(null, null, null, null,
                        "key:" + keyService.prefixOf(rawKey),
                        "AUTHENTICATE", request.getRequestURI(), false,
                        verification.reason(), request);
            }
            reject(response, verification.reason());
            return;
        }

        AgentKeyContext context = verification.context();
        try {
            keyService.touch(context.keyId());
        } catch (RuntimeException ignored) {
            // A last-used timestamp failure must not block an otherwise valid read.
        }
        AgentKeyContextHolder.set(context);
        UserContext.set(new CurrentUser(context.userId(), context.mailboxAddress(), "agent-key"));
        try {
            chain.doFilter(request, response);
        } finally {
            AgentKeyContextHolder.clear();
            UserContext.clear();
        }
    }

    private void auditMissing(HttpServletRequest request) {
        auditService.record(null, null, null, null, "anonymous", "AUTHENTICATE",
                request.getRequestURI(), false, "MISSING_KEY", request);
    }

    private String extractRawKey(HttpServletRequest request) {
        String header = request.getHeader("X-SMail-Key");
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authorization.substring(7).trim();
            return token.startsWith(KEY_PREFIX) ? token : null;
        }
        return null;
    }

    private void reject(HttpServletResponse response, String reason) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), ApiResponse.fail(401, reason));
    }
}
