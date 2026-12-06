package com.smartmail.account.dto;

public record DisconnectAccountResponse(
        Long accountId,
        String status,
        boolean purgedData,
        long purgedItemsCount,
        Long newDefaultAccountId
) {
}
