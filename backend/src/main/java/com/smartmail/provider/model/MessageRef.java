package com.smartmail.provider.model;

public record MessageRef(
        AccountRef account,
        Long mailId,
        Long itemId,
        String providerMessageId
) {
}
