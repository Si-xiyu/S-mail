package com.smartmail.account.dto;

import java.util.List;

public record ImapSmtpTestResponse(
        boolean ok,
        boolean imapOk,
        String imapMessage,
        boolean smtpOk,
        String smtpMessage,
        String resolvedPreset,
        String imapHost,
        int imapPort,
        String smtpHost,
        int smtpPort,
        List<String> discoveredFolders
) {
}
