package com.smartmail.auth.service;

import com.smartmail.auth.dto.LoginRequest;
import com.smartmail.auth.dto.RegisterRequest;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.TokenBlacklistService;
import com.smartmail.common.security.TokenService;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceAndSecurityTest {

    @Test
    void registerNormalizesEmailBeforeCheckingDuplicate() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUser existing = new SysUser();
        existing.setId(1L);
        existing.setEmail("alice@smartmail.local");
        when(userMapper.findByEmail("alice@smartmail.local")).thenReturn(existing);

        AuthService service = new AuthService(
                userMapper,
                new BCryptPasswordEncoder(),
                new TokenService("secret-123456", 3600),
                mock(UserSettingService.class),
                mock(CategoryService.class),
                new TokenBlacklistService()
        );

        assertThatThrownBy(() -> service.register(new RegisterRequest("  ALICE@smartmail.local ", "Alice", "Password123!")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("already registered");
        verify(userMapper).findByEmail("alice@smartmail.local");
    }

    @Test
    void logoutRevokesTokenInBlacklistService() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        TokenService tokenService = new TokenService("secret-123456", 3600);
        TokenBlacklistService blacklist = new TokenBlacklistService();
        AuthService service = new AuthService(
                userMapper,
                new BCryptPasswordEncoder(),
                tokenService,
                mock(UserSettingService.class),
                mock(CategoryService.class),
                blacklist
        );

        String token = tokenService.createToken(42L);
        assertThat(blacklist.isRevoked(token)).isFalse();

        service.logout("Bearer " + token);
        assertThat(blacklist.isRevoked(token)).isTrue();
    }

    @Test
    void loginRejectsWrongPasswordWith401() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        SysUser user = new SysUser();
        user.setId(1L);
        user.setEmail("demo@smartmail.local");
        user.setUsername("Demo");
        user.setPasswordHash(encoder.encode("Password123!"));
        user.setStatus("ACTIVE");
        when(userMapper.findByEmail("demo@smartmail.local")).thenReturn(user);

        AuthService service = new AuthService(
                userMapper,
                encoder,
                new TokenService("secret-123456", 3600),
                mock(UserSettingService.class),
                mock(CategoryService.class),
                new TokenBlacklistService()
        );

        assertThat(service.login(new LoginRequest("DEMO@smartmail.local", "Password123!")).userId()).isEqualTo(1L);
        assertThatThrownBy(() -> service.login(new LoginRequest("demo@smartmail.local", "wrong")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(401);
    }
}
