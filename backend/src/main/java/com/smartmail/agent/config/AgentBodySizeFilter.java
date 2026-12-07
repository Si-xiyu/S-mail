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

    private final long maxRequestBytes;

    public AgentBodySizeFilter(
            @Value("${smartmail.agent-approval.max-request-bytes:33554432}") long maxRequestBytes) {
        this.maxRequestBytes = maxRequestBytes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod())
                || !"/api/v1/agent/mail/send".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (maxRequestBytes > 0 && request.getContentLengthLong() > maxRequestBytes) {
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":413,\"message\":\"请求体超过限制\",\"data\":null}");
            return;
        }
        chain.doFilter(request, response);
    }
}
