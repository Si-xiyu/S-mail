package com.smartmail.provider.imap;

public record ImapSmtpCredentials(
        String emailAddress,
        String username,
        String authCode,
        String preset,
        String imapHost,
        int imapPort,
        String imapSecurity,
        String smtpHost,
        int smtpPort,
        String smtpSecurity,
        boolean autoSavedSentByServer
) {
    @Override
    public String toString() {
        return "ImapSmtpCredentials{" +
                "emailAddress='" + emailAddress + '\'' +
                ", preset='" + preset + '\'' +
                ", imapHost='" + imapHost + ':' + imapPort + " (" + imapSecurity + ")'" +
                ", smtpHost='" + smtpHost + ':' + smtpPort + " (" + smtpSecurity + ")'" +
                ", authCode='****'" +
                '}';
    }
}
