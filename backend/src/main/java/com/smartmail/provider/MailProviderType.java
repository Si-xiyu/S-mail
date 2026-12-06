package com.smartmail.provider;

public enum MailProviderType {
    SMARTMAIL,
    GMAIL,
    IMAP_SMTP;

    public static MailProviderType fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("providerType cannot be blank");
        }
        return MailProviderType.valueOf(value.trim().toUpperCase());
    }
}
