package com.smartmail.provider;

import java.util.List;

/**
 * Result of testing an IMAP/SMTP configuration before it is bound. The
 * response deliberately contains no secret material.
 */
public record ProviderConnectionTest(
        boolean ok,
        boolean imapOk,
        String imapMessage,
        boolean smtpOk,
        String smtpMessage,
        String preset,
        String imapHost,
        int imapPort,
        String imapSecurity,
        String smtpHost,
        int smtpPort,
        String smtpSecurity,
        List<Folder> folders) {

    public record Folder(String remoteName, String localFolder, int messageCount, int unreadCount) {
    }
}
