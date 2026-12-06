package com.smartmail.provider.model;

import com.smartmail.provider.MailProviderType;

public record AccountRef(
        Long accountId,
        Long userId,
        MailProviderType providerType,
        String providerAccountId,
        String emailAddress,
        String displayName
) {
}
