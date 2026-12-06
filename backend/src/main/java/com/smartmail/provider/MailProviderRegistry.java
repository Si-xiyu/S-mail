package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
public class MailProviderRegistry {

    private final Map<MailProviderType, MailProvider> providers = new EnumMap<>(MailProviderType.class);

    public MailProviderRegistry(List<MailProvider> providerList) {
        for (MailProvider provider : providerList) {
            providers.put(provider.getProviderType(), provider);
        }
    }

    public MailProvider getRequired(MailProviderType providerType) {
        MailProvider provider = providers.get(providerType);
        if (provider == null) {
            throw new BusinessException(400, "不支持的邮箱服务商: " + providerType);
        }
        return provider;
    }

    public MailProvider getRequired(String providerType) {
        try {
            return getRequired(MailProviderType.fromString(providerType));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(400, "不支持的邮箱服务商: " + providerType);
        }
    }

    public List<MailProvider> listAll() {
        List<MailProvider> ordered = new ArrayList<>();
        for (MailProviderType type : MailProviderType.values()) {
            MailProvider provider = providers.get(type);
            if (provider != null) {
                ordered.add(provider);
            }
        }
        return ordered;
    }
}
