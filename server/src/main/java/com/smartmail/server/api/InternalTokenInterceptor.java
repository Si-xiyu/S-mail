package com.smartmail.server.api;

import com.smartmail.server.config.NativeServerProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class InternalTokenInterceptor implements HandlerInterceptor {
    public static final String HEADER = "X-SMail-Server-Token";
    private static final byte[] UNAUTHORIZED = "{\"code\":\"UNAUTHORIZED\",\"message\":\"invalid server token\"}"
            .getBytes(StandardCharsets.UTF_8);

    private final NativeServerProperties properties;
    public InternalTokenInterceptor(NativeServerProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String supplied = request.getHeader(HEADER);
        if (tokenMatches(supplied, properties.getToken())) {
            return true;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(UNAUTHORIZED);
        return false;
    }

    private static boolean tokenMatches(String supplied, String expected) {
        if (supplied == null || expected == null || expected.isBlank()) return false;
        return MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }
}
