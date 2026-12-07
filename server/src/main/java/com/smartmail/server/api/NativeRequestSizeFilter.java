package com.smartmail.server.api;

import com.smartmail.server.config.NativeServerProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Rejects oversized outbound submissions before Jackson buffers the base64 body. The limit is
 * deliberately larger than the message limit because JSON/base64 expands the payload.
 */
@Component
public class NativeRequestSizeFilter extends OncePerRequestFilter {
    private static final byte[] TOO_LARGE = "{\"code\":\"MESSAGE_TOO_LARGE\","
            .concat("\"message\":\"request body exceeds the configured message size\"}")
            .getBytes(StandardCharsets.UTF_8);

    private final long maxRequestBytes;

    public NativeRequestSizeFilter(NativeServerProperties properties) {
        long message = Math.max(1024, properties.getMaxMessageBytes());
        this.maxRequestBytes = message > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : message * 2 + 1024 * 1024;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod())
                || !request.getRequestURI().endsWith("/messages");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String transferEncoding = request.getHeader("Transfer-Encoding");
        long length = request.getContentLengthLong();
        if ((transferEncoding != null && transferEncoding.toLowerCase().contains("chunked"))
                || length > maxRequestBytes) {
            response.setStatus(413);
            response.setContentType("application/json;charset=UTF-8");
            response.getOutputStream().write(TOO_LARGE);
            return;
        }
        filterChain.doFilter(request, response);
    }
}
