package com.smartmail.common.security;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class AuthTokenFilter extends OncePerRequestFilter {
    private final TokenService tokenService;
    private final SysUserMapper userMapper;
    private final TokenBlacklistService blacklistService;

    public AuthTokenFilter(TokenService tokenService, SysUserMapper userMapper) {
        this(tokenService, userMapper, null);
    }

    @Autowired
    public AuthTokenFilter(
            TokenService tokenService,
            SysUserMapper userMapper,
            TokenBlacklistService blacklistService
    ) {
        this.tokenService = tokenService;
        this.userMapper = userMapper;
        this.blacklistService = blacklistService;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain chain)
            throws ServletException, IOException {
        try {
            String header = request.getHeader("Authorization");
            if (header != null && header.startsWith("Bearer ")) {
                String token = header.substring(7);
                if (blacklistService == null || !blacklistService.isRevoked(token)) {
                    try {
                        Long userId = tokenService.verify(token);
                        SysUser user = userMapper.selectById(userId);
                        if (user != null && "ACTIVE".equals(user.getStatus())) {
                            UserContext.set(new CurrentUser(user.getId(), user.getEmail(), user.getUsername()));
                        }
                    } catch (BusinessException ignored) {
                        // Invalid or expired tokens are handled as an unauthenticated request.
                    }
                }
            }
            chain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }
}
