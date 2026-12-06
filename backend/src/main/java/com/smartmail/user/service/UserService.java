package com.smartmail.user.service;

import com.smartmail.account.service.MailAccountService;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.user.dto.ChangePasswordRequest;
import com.smartmail.user.dto.UpdateProfileRequest;
import com.smartmail.user.dto.UserProfileResponse;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class UserService {
    private final SysUserMapper userMapper;
    private final UserSettingService settingService;
    private final CategoryService categoryService;
    private final PasswordEncoder passwordEncoder;
    private final MailAccountService mailAccountService;

    public UserService(SysUserMapper userMapper, UserSettingService settingService, CategoryService categoryService) {
        this(userMapper, settingService, categoryService, null, null);
    }

    public UserService(
            SysUserMapper userMapper,
            UserSettingService settingService,
            CategoryService categoryService,
            PasswordEncoder passwordEncoder
    ) {
        this(userMapper, settingService, categoryService, passwordEncoder, null);
    }

    @Autowired
    public UserService(
            SysUserMapper userMapper,
            UserSettingService settingService,
            CategoryService categoryService,
            PasswordEncoder passwordEncoder,
            MailAccountService mailAccountService
    ) {
        this.userMapper = userMapper;
        this.settingService = settingService;
        this.categoryService = categoryService;
        this.passwordEncoder = passwordEncoder;
        this.mailAccountService = mailAccountService;
    }

    public UserProfileResponse me() {
        Long userId = UserContext.requireUserId();
        SysUser user = requireUser(userId);
        categoryService.ensureDefaultCategories(userId);
        return toProfile(user);
    }

    @Transactional
    public UserProfileResponse updateProfile(UpdateProfileRequest request) {
        Long userId = UserContext.requireUserId();
        SysUser user = requireUser(userId);
        user.setUsername(request.username().trim());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return toProfile(user);
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request) {
        Long userId = UserContext.requireUserId();
        SysUser user = requireUser(userId);
        if (passwordEncoder == null || !passwordEncoder.matches(request.oldPassword(), user.getPasswordHash())) {
            throw new BusinessException(400, "原密码不正确");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
    }

    private SysUser requireUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(404, "User not found");
        }
        return user;
    }

    private UserProfileResponse toProfile(SysUser user) {
        String mailDomain = mailAccountService != null ? mailAccountService.getMailDomain() : "smartmail.local";
        boolean selfProvisionEnabled = mailAccountService == null || mailAccountService.isSelfProvisionEnabled();
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getStatus(),
                settingService.toResponse(settingService.ensure(user.getId())),
                user.getDefaultAccountId(),
                mailDomain,
                selfProvisionEnabled
        );
    }
}
