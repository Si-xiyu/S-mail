package com.smartmail.provider.model;

import java.util.List;

public record SearchResult(
        List<MessagePage.SummaryItem> items,
        long total
) {
}
