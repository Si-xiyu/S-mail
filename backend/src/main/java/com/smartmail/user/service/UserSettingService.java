package com.smartmail.user.service;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.user.dto.UpdateUserSettingRequest;
import com.smartmail.user.dto.UserSettingResponse;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.mapper.UserSettingMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Service
public class UserSettingService {
    private final UserSettingMapper settingMapper;
    private final ApiKeyCryptoService cryptoService;

    public UserSettingService(UserSettingMapper settingMapper) {
        this(settingMapper, new ApiKeyCryptoService());
    }

    @Autowired
    public UserSettingService(UserSettingMapper settingMapper, ApiKeyCryptoService cryptoService) {
        this.settingMapper = settingMapper;
        this.cryptoService = cryptoService != null ? cryptoService : new ApiKeyCryptoService();
    }

    @Transactional
    public UserSetting ensure(Long userId) {
        UserSetting setting = settingMapper.findByUserId(userId);
        if (setting != null) {
            return setting;
        }
        LocalDateTime now = LocalDateTime.now();
        setting = defaults(userId);
        setting.setCreatedAt(now);
        setting.setUpdatedAt(now);
        settingMapper.insert(setting);
        return setting;
    }

    /**
     * Read-only lookup for GET paths. It returns the same defaults as ensure() without
     * inserting a row, so listing or opening mail never writes user settings.
     */
    public UserSetting findOrDefault(Long userId) {
        UserSetting setting = settingMapper.findByUserId(userId);
        return setting != null ? setting : defaults(userId);
    }

    private UserSetting defaults(Long userId) {
        UserSetting setting = new UserSetting();
        setting.setUserId(userId);
        setting.setAiEnabled(true);
        setting.setAgentAutoWriteEnabled(false);
        setting.setPreSendCheckEnabled(true);
        return setting;
    }

    @Transactional
    public UserSettingResponse update(Long userId, UpdateUserSettingRequest request) {
        UserSetting setting = ensure(userId);
        if (request.aiEnabled() != null) {
            setting.setAiEnabled(request.aiEnabled());
        }
        if (request.agentAutoWriteEnabled() != null) {
            setting.setAgentAutoWriteEnabled(request.agentAutoWriteEnabled());
        }
        if (request.preSendCheckEnabled() != null) {
            setting.setPreSendCheckEnabled(request.preSendCheckEnabled());
        }
        if (request.llmProvider() != null) {
            String p = request.llmProvider().trim();
            setting.setLlmProvider(p.isEmpty() ? null : p);
        }
        if (request.llmBaseUrl() != null) {
            setting.setLlmBaseUrl(normalizeAndValidateBaseUrl(request.llmBaseUrl()));
        }
        if (request.llmModel() != null) {
            String m = request.llmModel().trim();
            setting.setLlmModel(m.isEmpty() ? null : m);
        }
        if (Boolean.TRUE.equals(request.clearApiKey())) {
            setting.setLlmApiKeyEncrypted(null);
        } else if (request.llmApiKey() != null && !request.llmApiKey().isBlank()) {
            setting.setLlmApiKeyEncrypted(cryptoService.encrypt(request.llmApiKey()));
        }
        setting.setUpdatedAt(LocalDateTime.now());
        settingMapper.updateById(setting);
        return toResponse(setting);
    }

    public UserSettingResponse toResponse(UserSetting setting) {
        String plain = decryptApiKey(setting);
        boolean hasKey = plain != null && !plain.isBlank();
        return new UserSettingResponse(
                setting.getAiEnabled(),
                setting.getAgentAutoWriteEnabled(),
                setting.getLlmProvider(),
                setting.getLlmBaseUrl(),
                setting.getLlmModel(),
                hasKey,
                hasKey ? cryptoService.mask(plain) : null,
                !Boolean.FALSE.equals(setting.getPreSendCheckEnabled())
        );
    }

    public String decryptApiKey(UserSetting setting) {
        if (setting == null) {
            return null;
        }
        return cryptoService.decrypt(setting.getLlmApiKeyEncrypted());
    }

    public boolean isLlmConfigured(UserSetting setting) {
        if (setting == null || isBlank(setting.getLlmBaseUrl()) || isBlank(setting.getLlmModel())) {
            return false;
        }
        String key = decryptApiKey(setting);
        if (!isBlank(key)) {
            return true;
        }
        return isLocalOllama(setting.getLlmProvider(), setting.getLlmBaseUrl());
    }

    public Map<String, Object> buildPluginConfig(UserSetting setting, boolean globalLlmEnabled) {
        Map<String, Object> config = new LinkedHashMap<>();
        boolean aiPluginEnabled = setting == null || !Boolean.FALSE.equals(setting.getAiEnabled());
        boolean configured = isLlmConfigured(setting);
        boolean llmEnabled = globalLlmEnabled && aiPluginEnabled && configured;
        config.put("aiPluginEnabled", aiPluginEnabled);
        config.put("llmEnabled", llmEnabled);
        config.put("ragEnabled", true);
        if (configured && setting != null) {
            config.put("provider", !isBlank(setting.getLlmProvider()) ? setting.getLlmProvider().trim() : "OPENAI_COMPAT");
            config.put("baseUrl", setting.getLlmBaseUrl().trim());
            config.put("model", setting.getLlmModel().trim());
            String key = decryptApiKey(setting);
            if (!isBlank(key)) {
                config.put("apiKey", key);
            }
        } else {
            config.put("provider", "RULES");
        }
        return config;
    }

    private String normalizeAndValidateBaseUrl(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lowered = trimmed.toLowerCase(Locale.ROOT);
        if (!lowered.startsWith("http://") && !lowered.startsWith("https://")) {
            throw new BusinessException(400, "Base URL 必须以 http:// 或 https:// 开头");
        }
        return trimmed.replaceAll("/+$", "");
    }

    private boolean isLocalOllama(String provider, String baseUrl) {
        if (provider != null && "OLLAMA".equalsIgnoreCase(provider.trim())) {
            return true;
        }
        try {
            String host = URI.create(baseUrl.trim()).getHost();
            return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
        } catch (Exception ex) {
            return false;
        }
    }

    private boolean isBlank(String val) {
        return val == null || val.isBlank();
    }
}
