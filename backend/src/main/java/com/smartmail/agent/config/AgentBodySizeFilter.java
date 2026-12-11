package com.smartmail.agent.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * JSON 请求不走 multipart 上限，这里给 Agent 发信入口单独加 Content-Length 限制。
 * 超过限制时在进入控制器和 Base64 解码前拒绝，避免大请求占用堆内存。
 */
@Component
public class AgentBodySizeFilter extends OncePerRequestFilter {

    private static final String SEND_PATH = "/api/v1/agent/mail/send";
    private static final String MCP_PATH = "/mcp";

    private final long maxRequestBytes;
    private final long maxMcpRequestBytes;

    public AgentBodySizeFilter(
            @Value("${smartmail.agent-approval.max-request-bytes:33554432}") long maxRequestBytes,
            @Value("${smartmail.mcp.max-request-bytes:1048576}") long maxMcpRequestBytes) {
        this.maxRequestBytes = maxRequestBytes;
        this.maxMcpRequestBytes = maxMcpRequestBytes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return !SEND_PATH.equals(path) && !MCP_PATH.equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long limit = MCP_PATH.equals(request.getRequestURI()) ? maxMcpRequestBytes : maxRequestBytes;
        if (limit > 0 && request.getContentLengthLong() > limit) {
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":413,\"message\":\"请求体超过限制\",\"data\":null}");
            return;
        }
        chain.doFilter(request, response);
    }
}
