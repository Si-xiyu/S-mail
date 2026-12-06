package com.smartmail.provider.model;

public record ThreadRef(
        AccountRef account,
        Long threadId,
        String providerThreadId
) {
}
