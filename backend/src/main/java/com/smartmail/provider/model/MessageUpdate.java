package com.smartmail.provider.model;

public record MessageUpdate(
        Boolean read,
        Boolean starred,
        String folder,
        Boolean deleted
) {
}
