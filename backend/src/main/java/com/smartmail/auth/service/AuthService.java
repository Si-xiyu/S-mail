package com.smartmail.auth.service;

import com.smartmail.auth.dto.AuthResponse;
import com.smartmail.auth.dto.LoginRequest;
import com.smartmail.auth.dto.RegisterRequest;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.TokenBlacklistService;
import com.smartmail.common.security.TokenService;
import com.smartmail.common.security.UserContext;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import com.smartmail.user.service.UserSettingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Locale;

@Service
public class AuthService {
    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final UserSettingService settingService;
    private final CategoryService categoryService;
    private final TokenBlacklistService blacklistService;
    @Value("${smartmail.project-mail.domain:}")
    private String projectMailDomain = "";

    public AuthService(
            SysUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            TokenService tokenService,
            UserSettingService settingService,
            CategoryService categoryService
    ) {
        this(userMapper, passwordEncoder, tokenService, settingService, categoryService, null);
    }

    @Autowired
    public AuthService(
            SysUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            TokenService tokenService,
            UserSettingService settingService,
            CategoryService categoryService,
            TokenBlacklistService blacklistService
    ) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.settingService = settingService;
        this.categoryService = categoryService;
        this.blacklistService = blacklistService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (!projectMailDomain.isBlank() && normalizedEmail.endsWith("@" + projectMailDomain.toLowerCase(Locale.ROOT))) {
            throw new BusinessException(400, "项目域名邮箱须由管理员开通，再在工作台连接");
        }
        if (userMapper.findByEmail(normalizedEmail) != null) {
            throw new BusinessException("Email is already registered");
        }
        SysUser user = new SysUser();
        user.setEmail(normalizedEmail);
        user.setUsername(request.username().trim());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setStatus("ACTIVE");
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.insert(user);
        settingService.ensure(user.getId());
        categoryService.ensureDefaultCategories(user.getId());
        return toAuthResponse(user);
    }

    public AuthResponse login(LoginRequest request) {
        SysUser user = userMapper.findByEmail(request.email().trim().toLowerCase());
        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BusinessException(401, "Email or password is incorrect");
        }
        if (!"ACTIVE".equals(user.getStatus())) {
            throw new BusinessException(403, "Account is disabled");
        }
        return toAuthResponse(user);
    }

    public void logout(String authorizationHeader) {
        if (blacklistService == null || authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return;
        }
        String token = authorizationHeader.substring(7);
        try {
            TokenService.TokenClaims claims = tokenService.parseClaims(token);
            blacklistService.revoke(token, claims.expiresAtEpochSeconds());
        } catch (BusinessException ignored) {
            // Invalid or already-expired tokens do not need to be blacklisted.
        }
    }

    public AuthResponse refresh() {
        Long userId = UserContext.requireUserId();
        SysUser user = userMapper.selectById(userId);
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            throw new BusinessException(401, "请先登录");
        }
        return toAuthResponse(user);
    }

    private AuthResponse toAuthResponse(SysUser user) {
        return new AuthResponse(tokenService.createToken(user.getId()), user.getId(), user.getEmail(), user.getUsername());
    }
}
