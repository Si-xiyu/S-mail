package com.smartmail.provider.model;

public record OperationResult(
        boolean success,
        String status,
        String message
) {
}
