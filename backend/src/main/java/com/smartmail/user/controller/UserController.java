package com.smartmail.user.controller;

import com.smartmail.ai.service.AiService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.user.dto.ChangePasswordRequest;
import com.smartmail.user.dto.TestLlmSettingRequest;
import com.smartmail.user.dto.TestLlmSettingResponse;
import com.smartmail.user.dto.UpdateProfileRequest;
import com.smartmail.user.dto.UpdateUserSettingRequest;
import com.smartmail.user.dto.UserProfileResponse;
import com.smartmail.user.dto.UserSettingResponse;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserService;
import com.smartmail.user.service.UserSettingService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
    private final UserService userService;
    private final UserSettingService settingService;
    private final AiService aiService;

    public UserController(UserService userService, UserSettingService settingService) {
        this(userService, settingService, null);
    }

    @Autowired
    public UserController(UserService userService, UserSettingService settingService, AiService aiService) {
        this.userService = userService;
        this.settingService = settingService;
        this.aiService = aiService;
    }

    @GetMapping("/me")
    public ApiResponse<UserProfileResponse> me() {
        return ApiResponse.ok(userService.me());
    }

    @PatchMapping("/me")
    public ApiResponse<UserProfileResponse> updateProfile(@Valid @RequestBody UpdateProfileRequest request) {
        return ApiResponse.ok(userService.updateProfile(request));
    }

    @PostMapping("/me/password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        userService.changePassword(request);
        return ApiResponse.ok();
    }

    @PatchMapping("/me/settings")
    public ApiResponse<UserSettingResponse> updateSettings(@RequestBody UpdateUserSettingRequest request) {
        return ApiResponse.ok(settingService.update(UserContext.requireUserId(), request));
    }

    @PostMapping("/me/settings/llm/test")
    public ApiResponse<TestLlmSettingResponse> testLlmSettings(@RequestBody(required = false) TestLlmSettingRequest request) {
        if (aiService == null) {
            throw new BusinessException(503, "Agent 服务未初始化");
        }
        Long userId = UserContext.requireUserId();
        UserSetting saved = settingService.ensure(userId);
        String provider = firstNonBlank(request != null ? request.llmProvider() : null, saved.getLlmProvider(), "OPENAI_COMPAT");
        String baseUrl = firstNonBlank(request != null ? request.llmBaseUrl() : null, saved.getLlmBaseUrl(), "");
        String model = firstNonBlank(request != null ? request.llmModel() : null, saved.getLlmModel(), "");
        String apiKey = firstNonBlank(request != null ? request.llmApiKey() : null, settingService.decryptApiKey(saved), "");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("provider", provider);
        payload.put("baseUrl", baseUrl);
        payload.put("model", model);
        if (!apiKey.isBlank()) {
            payload.put("apiKey", apiKey);
        }

        Map<String, Object> raw = aiService.testLlmConnection(payload);
        boolean ok = Boolean.TRUE.equals(raw.get("ok"));
        String respProvider = raw.get("provider") != null ? String.valueOf(raw.get("provider")) : provider;
        String respModel = raw.get("model") != null ? String.valueOf(raw.get("model")) : model;
        long latencyMs = raw.get("latencyMs") instanceof Number n ? n.longValue() : 0L;
        String message = raw.get("message") != null ? String.valueOf(raw.get("message")) : (ok ? "连接成功" : "连接失败");
        return ApiResponse.ok(new TestLlmSettingResponse(ok, respProvider, respModel, latencyMs, message));
    }

    private String firstNonBlank(String primary, String secondary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (secondary != null && !secondary.isBlank()) {
            return secondary.trim();
        }
        return fallback;
    }
}
