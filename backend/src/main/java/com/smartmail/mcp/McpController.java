package com.smartmail.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartmail.agentkey.security.AgentKeyContextHolder;
import com.smartmail.agentkey.service.AgentAccessAuditService;
import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.agentkey.service.AgentKeyService;
import com.smartmail.agentkey.service.AgentKeyVerification;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * MCP Streamable HTTP endpoint at {@code /mcp}.
 *
 * <p>The endpoint is stateless: every POST is a JSON-RPC 2.0 request (or batch),
 * the response is {@code application/json}. Authentication uses the same mailbox
 * scoped Agent Key as the REST agent API, passed as {@code X-SMail-Key} or
 * {@code Authorization: Bearer smk_...}. The Key is never echoed back.</p>
 */
@RestController
public class McpController {

    private static final Logger log = LoggerFactory.getLogger(McpController.class);
    private static final String KEY_HEADER = "X-SMail-Key";
    private static final String KEY_PREFIX = "smk_";

    private final McpServer server;
    private final AgentKeyService keys;
    private final AgentAccessAuditService audit;
    private final ObjectMapper json;
    private final List<String> allowedOrigins;

    public McpController(McpServer server, AgentKeyService keys, AgentAccessAuditService audit,
                         ObjectMapper json,
                         @Value("${smartmail.mcp.allowed-origins:http://localhost:*,http://127.0.0.1:*}")
                         String allowedOrigins) {
        this.server = server;
        this.keys = keys;
        this.audit = audit;
        this.json = json;
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
    }

    @PostMapping(value = "/mcp",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> rpc(
            @RequestBody(required = false) String body,
            @RequestHeader(value = KEY_HEADER, required = false) String headerKey,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest request) {
        if (!originAllowed(request.getHeader("Origin"))) {
            return error(HttpStatus.FORBIDDEN, null, -32600, "Origin 不被允许");
        }
        JsonNode root;
        try {
            root = body == null || body.isBlank() ? null : json.readTree(body);
        } catch (Exception ex) {
            return error(HttpStatus.OK, null, -32700, "JSON-RPC 解析失败");
        }
        if (root == null || (!root.isObject() && !root.isArray())) {
            return error(HttpStatus.OK, null, -32600, "请求必须是 JSON-RPC 2.0 对象或批量数组");
        }

        String rawKey = extractRawKey(headerKey, authorization);
        if (rawKey == null || rawKey.isBlank()) {
            audit.record(null, null, null, null, "anonymous", "AUTHENTICATE",
                    request.getRequestURI(), false, "MISSING_KEY", request);
            return error(HttpStatus.UNAUTHORIZED, idOf(root), -32001,
                    "缺少 Agent Key，请在 X-SMail-Key 或 Authorization: Bearer 中提供");
        }
        AgentKeyVerification verification = keys.verify(rawKey);
        if (!verification.valid()) {
            if (verification.context() != null) {
                audit.record(verification.context(), "AUTHENTICATE", request.getRequestURI(),
                        false, verification.reason(), request);
            } else {
                audit.record(null, null, null, null, "key:" + keys.prefixOf(rawKey),
                        "AUTHENTICATE", request.getRequestURI(), false, verification.reason(), request);
            }
            return error(HttpStatus.UNAUTHORIZED, idOf(root), -32001, verification.reason());
        }

        AgentKeyContext context = verification.context();
        try {
            keys.touch(context.keyId());
        } catch (RuntimeException ignored) {
            // A last-used timestamp failure must not block an otherwise valid call.
        }

        AgentKeyContextHolder.set(context);
        UserContext.set(new CurrentUser(context.userId(), context.mailboxAddress(), "agent-key"));
        try {
            JsonNode response = server.handle(root, context, rawKey, request);
            if (response == null) {
                return ResponseEntity.status(HttpStatus.ACCEPTED).build();
            }
            return ResponseEntity.ok(json.writeValueAsString(response));
        } catch (Exception ex) {
            log.error("MCP 请求处理失败", ex);
            return error(HttpStatus.OK, idOf(root), -32603, "MCP 服务内部错误");
        } finally {
            AgentKeyContextHolder.clear();
            UserContext.clear();
        }
    }

    private boolean originAllowed(String origin) {
        if (origin == null || origin.isBlank()) {
            // 非浏览器客户端（dsh、Codex、curl）不带 Origin，直接放行。
            return true;
        }
        String candidate = origin.trim().toLowerCase(Locale.ROOT);
        for (String configured : allowedOrigins) {
            String pattern = configured.toLowerCase(Locale.ROOT);
            if (pattern.endsWith(":*")) {
                String prefix = pattern.substring(0, pattern.length() - 2);
                if (candidate.equals(prefix) || candidate.startsWith(prefix + ":")) {
                    return true;
                }
            } else if (pattern.equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private String extractRawKey(String headerKey, String authorization) {
        if (headerKey != null && !headerKey.isBlank()) {
            return headerKey.trim();
        }
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authorization.substring(7).trim();
            return token.startsWith(KEY_PREFIX) ? token : null;
        }
        return null;
    }

    private JsonNode idOf(JsonNode root) {
        if (root == null || !root.isObject()) {
            return null;
        }
        JsonNode id = root.get("id");
        return id == null || id.isNull() ? null : id;
    }

    private ResponseEntity<String> error(HttpStatus status, JsonNode id, int code, String message) {
        ObjectNode response = json.createObjectNode();
        response.put("jsonrpc", "2.0");
        if (id == null) {
            response.putNull("id");
        } else {
            response.set("id", id);
        }
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message);
        try {
            return ResponseEntity.status(status)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(response));
        } catch (Exception ex) {
            return ResponseEntity.status(status).build();
        }
    }
}
