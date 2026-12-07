package com.smartmail.provider;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class JakartaImapSmtpConnectionFactoryTest {
    private final JakartaImapSmtpConnectionFactory factory = new JakartaImapSmtpConnectionFactory(5000, 10000, new ProviderHostPolicy("", false));

    @Test
    void sslSettingsUseImplicitTlsProtocols() {
        var settings = new ImapSmtpSettings("CUSTOM", "imap.example.net", 993, "SSL",
                "smtp.example.net", 465, "SSL");

        Properties imap = factory.imapProperties(settings);
        assertThat(imap.getProperty("mail.store.protocol")).isEqualTo("imaps");
        assertThat(imap.getProperty("mail.imaps.host")).isEqualTo("imap.example.net");
        assertThat(imap.getProperty("mail.imaps.port")).isEqualTo("993");
        assertThat(imap.getProperty("mail.imaps.ssl.enable")).isEqualTo("true");
        assertThat(imap.getProperty("mail.imaps.ssl.checkserveridentity")).isEqualTo("true");
        assertThat(imap.getProperty("mail.imaps.connectiontimeout")).isEqualTo("5000");
        assertThat(imap.getProperty("mail.imaps.timeout")).isEqualTo("10000");

        Properties smtp = factory.smtpProperties(settings);
        assertThat(smtp.getProperty("mail.transport.protocol")).isEqualTo("smtps");
        assertThat(smtp.getProperty("mail.smtps.ssl.enable")).isEqualTo("true");
        assertThat(smtp.getProperty("mail.smtps.auth")).isEqualTo("true");
    }

    @Test
    void startTlsRequiresTlsUpgradeOnCleartextPorts() {
        var settings = new ImapSmtpSettings("CUSTOM", "imap.example.net", 143, "STARTTLS",
                "smtp.example.net", 587, "STARTTLS");

        Properties imap = factory.imapProperties(settings);
        assertThat(imap.getProperty("mail.store.protocol")).isEqualTo("imap");
        assertThat(imap.getProperty("mail.imap.starttls.enable")).isEqualTo("true");
        assertThat(imap.getProperty("mail.imap.starttls.required")).isEqualTo("true");

        Properties smtp = factory.smtpProperties(settings);
        assertThat(smtp.getProperty("mail.transport.protocol")).isEqualTo("smtp");
        assertThat(smtp.getProperty("mail.smtp.starttls.enable")).isEqualTo("true");
        assertThat(smtp.getProperty("mail.smtp.starttls.required")).isEqualTo("true");
    }

    @Test
    void plainModeLeavesTlsDisabledForExplicitOptOut() {
        var settings = new ImapSmtpSettings("CUSTOM", "imap.example.net", 143, "NONE",
                "smtp.example.net", 25, "NONE");

        Properties imap = factory.imapProperties(settings);
        assertThat(imap.getProperty("mail.imap.starttls.enable")).isNull();
        assertThat(imap.getProperty("mail.imaps.ssl.enable")).isNull();
        Properties smtp = factory.smtpProperties(settings);
        assertThat(smtp.getProperty("mail.smtp.starttls.enable")).isNull();
        assertThat(smtp.getProperty("mail.smtps.ssl.enable")).isNull();
    }
}
