package com.smartmail.provider.model;

public record ListMessagesQuery(
        String folder,
        int page,
        int pageSize
) {
}
