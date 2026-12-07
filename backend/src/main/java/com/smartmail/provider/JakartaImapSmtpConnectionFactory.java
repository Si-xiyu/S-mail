package com.smartmail.provider;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Properties;

@Component
class JakartaImapSmtpConnectionFactory implements ImapSmtpConnectionFactory {
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final ProviderHostPolicy hostPolicy;

    JakartaImapSmtpConnectionFactory(
            @Value("${smartmail.provider.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${smartmail.provider.read-timeout-ms:10000}") int readTimeoutMs,
            ProviderHostPolicy hostPolicy) {
        this.connectTimeoutMs = Math.max(1000, connectTimeoutMs);
        this.readTimeoutMs = Math.max(1000, readTimeoutMs);
        this.hostPolicy = hostPolicy;
    }

    @Override
    public Store connectImap(ImapSmtpSettings settings, String email, String secret) throws MessagingException {
        hostPolicy.check(settings);
        String protocol = isSsl(settings.imapSecurity()) ? "imaps" : "imap";
        Store store = Session.getInstance(imapProperties(settings)).getStore(protocol);
        store.connect(settings.imapHost(), settings.imapPort(), email, secret);
        return store;
    }

    @Override
    public Transport connectSmtp(ImapSmtpSettings settings, String email, String secret) throws MessagingException {
        hostPolicy.check(settings);
        String protocol = isSsl(settings.smtpSecurity()) ? "smtps" : "smtp";
        Transport transport = Session.getInstance(smtpProperties(settings)).getTransport(protocol);
        transport.connect(settings.smtpHost(), settings.smtpPort(), email, secret);
        return transport;
    }

    Properties imapProperties(ImapSmtpSettings settings) {
        boolean ssl = isSsl(settings.imapSecurity());
        String prefix = ssl ? "mail.imaps." : "mail.imap.";
        Properties props = new Properties();
        props.setProperty("mail.store.protocol", ssl ? "imaps" : "imap");
        props.setProperty(prefix + "host", settings.imapHost());
        props.setProperty(prefix + "port", String.valueOf(settings.imapPort()));
        props.setProperty(prefix + "connectiontimeout", String.valueOf(connectTimeoutMs));
        props.setProperty(prefix + "timeout", String.valueOf(readTimeoutMs));
        props.setProperty(prefix + "writetimeout", String.valueOf(readTimeoutMs));
        props.setProperty(prefix + "peek", "true");
        props.setProperty(prefix + "auth", "true");
        props.setProperty(prefix + "quitwait", "false");
        if (ssl) {
            props.setProperty("mail.imaps.ssl.enable", "true");
            props.setProperty("mail.imaps.ssl.checkserveridentity", "true");
        } else if (isStartTls(settings.imapSecurity())) {
            props.setProperty("mail.imap.starttls.enable", "true");
            props.setProperty("mail.imap.starttls.required", "true");
        }
        return props;
    }

    Properties smtpProperties(ImapSmtpSettings settings) {
        boolean ssl = isSsl(settings.smtpSecurity());
        String prefix = ssl ? "mail.smtps." : "mail.smtp.";
        Properties props = new Properties();
        props.setProperty("mail.transport.protocol", ssl ? "smtps" : "smtp");
        props.setProperty(prefix + "host", settings.smtpHost());
        props.setProperty(prefix + "port", String.valueOf(settings.smtpPort()));
        props.setProperty(prefix + "auth", "true");
        props.setProperty(prefix + "connectiontimeout", String.valueOf(connectTimeoutMs));
        props.setProperty(prefix + "timeout", String.valueOf(readTimeoutMs));
        props.setProperty(prefix + "writetimeout", String.valueOf(readTimeoutMs));
        props.setProperty(prefix + "quitwait", "false");
        if (ssl) {
            props.setProperty("mail.smtps.ssl.enable", "true");
            props.setProperty("mail.smtps.ssl.checkserveridentity", "true");
        } else if (isStartTls(settings.smtpSecurity())) {
            props.setProperty("mail.smtp.starttls.enable", "true");
            props.setProperty("mail.smtp.starttls.required", "true");
        }
        return props;
    }

    private static boolean isSsl(String security) {
        return "SSL".equalsIgnoreCase(security);
    }

    private static boolean isStartTls(String security) {
        return "STARTTLS".equalsIgnoreCase(security);
    }
}
