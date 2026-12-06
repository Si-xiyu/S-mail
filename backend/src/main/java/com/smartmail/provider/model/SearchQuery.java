package com.smartmail.provider.model;

public record SearchQuery(
        String keyword,
        String folder,
        int page,
        int pageSize
) {
}
