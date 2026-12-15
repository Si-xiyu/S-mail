package com.smartmail.server.service;

import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Submission;
import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.springframework.stereotype.Component;

import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

@Component
public class SmtpSender {
    private final NativeServerProperties properties;

    public SmtpSender(NativeServerProperties properties) {
        this.properties = properties;
    }

    public void send(Submission submission, byte[] raw, List<String> recipients) throws DeliveryFailure {
        String mode = properties.getDelivery().getMode().trim().toLowerCase(Locale.ROOT);
        if ("relay".equals(mode)) {
            sendRelay(submission, raw, recipients);
        } else if ("direct".equals(mode)) {
            sendDirect(submission, raw, recipients);
        } else if ("disabled".equals(mode)) {
            throw new DeliveryFailure("outbound delivery is disabled", false);
        } else {
            throw new DeliveryFailure("unknown delivery mode: " + mode, false);
        }
    }

    private void sendRelay(Submission submission, byte[] raw, List<String> recipients) throws DeliveryFailure {
        String host = properties.getDelivery().getRelayHost();
        if (host == null || host.isBlank()) {
            throw new DeliveryFailure("relay host is not configured", false);
        }
        try {
            MimeMessage message = message(raw);
            Address[] addresses = addresses(recipients);
            String username = blankToNull(properties.getDelivery().getRelayUsername());
            String password = blankToNull(properties.getDelivery().getRelayPassword());
            sendVia(host, properties.getDelivery().getRelayPort(), username, password,
                    properties.getDelivery().isRelayStarttls(),
                    properties.getDelivery().isRelayStarttlsRequired(),
                    properties.getDelivery().isRelaySsl(), message, addresses);
        } catch (MessagingException ex) {
            throw classify(ex);
        }
    }

    private void sendDirect(Submission submission, byte[] raw, List<String> recipients) throws DeliveryFailure {
        Map<String, List<String>> byDomain = new LinkedHashMap<>();
        for (String recipient : recipients) {
            byDomain.computeIfAbsent(OutboundSubmissionService.domainOf(recipient), key -> new ArrayList<>())
                    .add(recipient);
        }
        for (Map.Entry<String, List<String>> entry : byDomain.entrySet()) {
            MessagingException last = null;
            for (String mx : mxHosts(entry.getKey())) {
                try {
                    sendVia(mx, 25, null, null, true, false, false, message(raw), addresses(entry.getValue()));
                    last = null;
                    break;
                } catch (MessagingException ex) {
                    DeliveryFailure failure = classify(ex);
                    if (failure.permanent()) throw failure;
                    last = ex;
                }
            }
            if (last != null) throw classify(last);
        }
    }

    private void sendVia(String host, int port, String username, String password, boolean starttls,
                         boolean starttlsRequired, boolean ssl, MimeMessage message, Address[] recipients)
            throws MessagingException {
        Session session = Session.getInstance(smtpProperties(host, port, username, password,
                starttls, starttlsRequired, ssl));
        Transport transport = session.getTransport("smtp");
        try {
            transport.connect(host, port, username, password);
            transport.sendMessage(message, recipients);
        } finally {
            try {
                transport.close();
            } catch (MessagingException ignored) {
            }
        }
    }

    private Properties smtpProperties(String host, int port, String username, String password, boolean starttls,
                                       boolean starttlsRequired, boolean ssl) {
        Properties props = new Properties();
        props.setProperty("mail.smtp.host", host);
        props.setProperty("mail.smtp.port", String.valueOf(port));
        props.setProperty("mail.smtp.auth", username != null ? "true" : "false");
        props.setProperty("mail.smtp.starttls.enable", String.valueOf(starttls));
        props.setProperty("mail.smtp.starttls.required", String.valueOf(starttls && starttlsRequired));
        props.setProperty("mail.smtp.ssl.enable", String.valueOf(ssl));
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        props.setProperty("mail.smtp.connectiontimeout",
                String.valueOf(properties.getDelivery().getConnectionTimeoutMs()));
        props.setProperty("mail.smtp.timeout", String.valueOf(properties.getDelivery().getTimeoutMs()));
        props.setProperty("mail.smtp.writetimeout", String.valueOf(properties.getDelivery().getTimeoutMs()));
        props.setProperty("mail.smtp.localhost", properties.getSmtp().getHostname());
        return props;
    }

    private MimeMessage message(byte[] raw) throws MessagingException {
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
    }

    private Address[] addresses(List<String> recipients) {
        return recipients.stream().map(value -> {
            try {
                return (Address) new InternetAddress(value);
            } catch (Exception ex) {
                throw new IllegalArgumentException("invalid stored recipient", ex);
            }
        }).toArray(Address[]::new);
    }

    private DeliveryFailure classify(MessagingException exception) {
        int code = 0;
        boolean permanent = false;
        Throwable current = exception;
        while (current != null) {
            if (current instanceof SMTPAddressFailedException address) code = address.getReturnCode();
            if (current instanceof SMTPSendFailedException send) code = send.getReturnCode();
            if (current instanceof SMTPSenderFailedException sender) code = sender.getReturnCode();
            if (current instanceof jakarta.mail.SendFailedException failed
                    && failed.getInvalidAddresses() != null && failed.getInvalidAddresses().length > 0) {
                permanent = true;
            }
            Throwable next = current.getCause();
            if (next == null && current instanceof MessagingException messaging) next = messaging.getNextException();
            current = next;
        }
        permanent = permanent || (code >= 500 && code < 600);
        String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
        return new DeliveryFailure(message, permanent);
    }

    private List<String> mxHosts(String domain) {
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            DirContext context = new InitialDirContext(env);
            try {
                Attributes attributes = context.getAttributes(domain, new String[]{"MX"});
                Attribute mx = attributes.get("MX");
                if (mx == null) return List.of(domain);
                List<Mx> values = new ArrayList<>();
                for (int i = 0; i < mx.size(); i++) {
                    String value = String.valueOf(mx.get(i)).trim();
                    String[] parts = value.split("\\s+");
                    if (parts.length >= 2) {
                        values.add(new Mx(Integer.parseInt(parts[0]), stripDot(parts[1])));
                    }
                }
                values.sort(Comparator.comparingInt(Mx::preference));
                if (values.isEmpty()) return List.of(domain);
                return values.stream().map(Mx::host).toList();
            } finally {
                context.close();
            }
        } catch (NamingException | RuntimeException ex) {
            // RFC 5321 fallback: when no MX is found, try the domain's address record.
            return List.of(domain);
        }
    }

    private static String stripDot(String value) {
        return value.endsWith(".") ? value.substring(0, value.length() - 1) : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record Mx(int preference, String host) {
    }

    public static final class DeliveryFailure extends Exception {
        private final boolean permanent;

        public DeliveryFailure(String message, boolean permanent) {
            super(message);
            this.permanent = permanent;
        }

        public boolean permanent() {
            return permanent;
        }
    }
}
