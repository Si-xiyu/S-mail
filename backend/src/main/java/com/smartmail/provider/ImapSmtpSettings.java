package com.smartmail.provider;

/**
 * Non-secret connection settings for an IMAP/SMTP mailbox. The password or
 * authorization code is kept separately in the encrypted credential column.
 */
record ImapSmtpSettings(
        String preset,
        String imapHost,
        int imapPort,
        String imapSecurity,
        String smtpHost,
        int smtpPort,
        String smtpSecurity) {

    @Override
    public String toString() {
        return "ImapSmtpSettings[preset=" + preset
                + ", imap=" + imapHost + ":" + imapPort + "/" + imapSecurity
                + ", smtp=" + smtpHost + ":" + smtpPort + "/" + smtpSecurity + "]";
    }
}
