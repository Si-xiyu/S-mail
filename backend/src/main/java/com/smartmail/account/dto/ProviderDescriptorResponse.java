package com.smartmail.account.dto;

import com.smartmail.provider.ProviderCapabilities;

public record ProviderDescriptorResponse(
        String providerType,
        ProviderCapabilities capabilities,
        String domain
) {
}
