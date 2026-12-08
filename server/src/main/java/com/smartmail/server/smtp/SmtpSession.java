package com.smartmail.server.smtp;

import com.smartmail.server.api.ApiException;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.service.InboundMailService;
import com.smartmail.server.service.MailboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class SmtpSession {
    private static final Logger log = LoggerFactory.getLogger(SmtpSession.class);

    private Socket socket;
    private final NativeServerProperties properties;
    private final MailboxService mailboxes;
    private final InboundMailService inbound;
    private final SSLContext sslContext;
    private InputStream input;
    private OutputStream output;

    private boolean helo;
    private String heloName;
    private boolean hasMailFrom;
    private String fromAddress;
    private final List<Mailbox> recipients = new ArrayList<>();

    SmtpSession(Socket socket, NativeServerProperties properties, MailboxService mailboxes,
                InboundMailService inbound, SSLContext sslContext) throws IOException {
        this.socket = socket;
        this.properties = properties;
        this.mailboxes = mailboxes;
        this.inbound = inbound;
        this.sslContext = sslContext;
        this.input = socket.getInputStream();
        this.output = socket.getOutputStream();
    }

    void run() throws IOException {
        write("220 " + properties.getSmtp().getHostname() + " ESMTP SMail Native");
        while (!socket.isClosed()) {
            byte[] line = readLine(input, properties.getSmtp().getMaxCommandLineBytes());
            if (line == null) return;
            String command = new String(line, StandardCharsets.UTF_8);
            try {
                dispatch(command);
            } catch (Reject rejection) {
                write(rejection.code + " " + rejection.getMessage());
            }
        }
    }

    private void dispatch(String line) throws IOException {
        if (line.isBlank()) {
            write("500 5.5.2 Empty command");
            return;
        }
        int space = line.indexOf(' ');
        String verb = (space < 0 ? line : line.substring(0, space)).trim().toUpperCase(Locale.ROOT);
        String argument = space < 0 ? "" : line.substring(space + 1).trim();
        switch (verb) {
            case "EHLO" -> ehlo(argument, true);
            case "HELO" -> ehlo(argument, false);
            case "MAIL" -> mail(argument);
            case "RCPT" -> rcpt(argument);
            case "DATA" -> data();
            case "RSET" -> reset();
            case "NOOP" -> write("250 2.0.0 Ok");
            case "QUIT" -> {
                write("221 2.0.0 Bye");
                socket.close();
            }
            case "VRFY" -> write("252 2.5.2 Cannot verify user");
            case "HELP" -> write("214 2.0.0 Commands: EHLO HELO MAIL RCPT DATA RSET NOOP QUIT");
            case "STARTTLS" -> startTls();
            case "AUTH" -> write("502 5.5.1 Authentication not supported");
            default -> write("500 5.5.1 Command unrecognized");
        }
    }

    private void ehlo(String argument, boolean extended) throws IOException {
        if (argument.isBlank()) throw new Reject(501, "5.5.2 EHLO requires a domain");
        helo = true;
        heloName = argument.trim();
        hasMailFrom = false;
        fromAddress = null;
        recipients.clear();
        if (!extended) {
            write("250 " + properties.getSmtp().getHostname());
            return;
        }
        write("250-" + properties.getSmtp().getHostname());
        if (sslContext != null && !(socket instanceof SSLSocket)) {
            write("250-STARTTLS");
        }
        write("250-SIZE " + properties.getMaxMessageBytes());
        write("250-8BITMIME");
        write("250-ENHANCEDSTATUSCODES");
        write("250 SMTPUTF8");
    }

    private void startTls() throws IOException {
        if (sslContext == null) throw new Reject(502, "5.5.1 STARTTLS not available");
        if (socket instanceof SSLSocket) throw new Reject(503, "5.5.1 TLS already active");
        write("220 2.0.0 Ready to start TLS");
        try {
            SSLSocket ssl = (SSLSocket) sslContext.getSocketFactory().createSocket(
                    socket, socket.getInetAddress().getHostAddress(), socket.getPort(), true);
            ssl.setUseClientMode(false);
            ssl.startHandshake();
            this.socket = ssl;
            this.input = ssl.getInputStream();
            this.output = ssl.getOutputStream();
            this.helo = false;
            resetState();
        } catch (IOException ex) {
            throw ex;
        }
    }

    private void mail(String argument) throws IOException {
        if (!helo) throw new Reject(503, "5.5.1 Send EHLO/HELO first");
        if (!argument.toUpperCase(Locale.ROOT).startsWith("FROM:")) {
            throw new Reject(501, "5.5.2 Syntax: MAIL FROM:<address>");
        }
        String path = argument.substring(5).trim();
        int space = path.indexOf(' ');
        if (space >= 0) path = path.substring(0, space);
        String parsed = unwrap(path);
        if (!parsed.isEmpty() && !plausibleAddress(parsed)) {
            throw new Reject(501, "5.1.7 Bad sender address syntax");
        }
        this.fromAddress = parsed.isEmpty() ? null : parsed;
        this.hasMailFrom = true;
        this.recipients.clear();
        write("250 2.1.0 Ok");
    }

    private void rcpt(String argument) throws IOException {
        if (!hasMailFrom) throw new Reject(503, "5.5.1 Need MAIL command");
        if (!argument.toUpperCase(Locale.ROOT).startsWith("TO:")) {
            throw new Reject(501, "5.5.2 Syntax: RCPT TO:<address>");
        }
        String path = argument.substring(3).trim();
        int space = path.indexOf(' ');
        if (space >= 0) path = path.substring(0, space);
        String address = unwrap(path);
        if (address.isEmpty() || !plausibleAddress(address)) {
            throw new Reject(501, "5.1.3 Bad recipient address syntax");
        }
        if (recipients.size() >= properties.getSmtp().getMaxRecipients()) {
            throw new Reject(452, "4.5.3 Too many recipients");
        }
        Mailbox mailbox;
        try {
            mailbox = mailboxes.byAddress(address);
        } catch (ApiException ex) {
            // Unknown, deleted, or foreign-domain recipients are indistinguishable to the sender.
            throw new Reject(550, "5.1.1 User unknown");
        }
        if (!recipients.contains(mailbox)) recipients.add(mailbox);
        write("250 2.1.5 Ok");
    }

    private void data() throws IOException {
        if (!hasMailFrom) throw new Reject(503, "5.5.1 Need MAIL command");
        if (recipients.isEmpty()) throw new Reject(503, "5.5.1 Need RCPT command");
        // Re-check every accepted recipient before accepting DATA. If any mailbox was deleted
        // between RCPT and DATA, ask the sender to retry instead of partially storing the message.
        for (Mailbox mailbox : recipients) {
            try {
                mailboxes.requireActive(mailbox.id());
            } catch (ApiException ex) {
                throw new Reject(451, "4.3.0 Recipient no longer available");
            }
        }
        write("354 End data with <CR><LF>.<CR><LF>");
        byte[] raw;
        try {
            raw = readData();
        } catch (TooLargeException ex) {
            write("552 5.3.4 Message size exceeds fixed maximum message size");
            drainData();
            resetState();
            return;
        }
        String firstId = null;
        try {
            List<byte[]> deliveryMessages = new ArrayList<>();
            for (Mailbox mailbox : recipients) {
                deliveryMessages.add(withEnvelopeHeaders(raw, mailbox.address()));
            }
            var deliveries = inbound.deliverAll(recipients, deliveryMessages, raw);
            if (!deliveries.isEmpty()) firstId = deliveries.get(0).messageId();
            write("250 2.0.0 Ok: queued as " + (firstId == null ? "unknown" : firstId));
        } catch (InboundMailService.MessageTooLargeException tooLarge) {
            write("552 5.3.4 Message size exceeds fixed maximum message size");
        } catch (InboundMailService.AttachmentLimitExceeded limit) {
            write("552 5.3.4 Too many message attachments");
        } catch (InboundMailService.InactiveMailbox inactive) {
            write("451 4.3.0 Recipient no longer available");
        } catch (RuntimeException ex) {
            log.error("Inbound message storage failed from {} to {}", fromAddress,
                    recipients.stream().map(Mailbox::address).toList(), ex);
            write("451 4.3.0 Temporary storage failure");
        } finally {
            resetState();
        }
    }

    private byte[] readData() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long max = properties.getMaxMessageBytes();
        while (true) {
            byte[] line = readLine(input, (int) Math.min(Integer.MAX_VALUE, max + 2));
            if (line == null) throw new IOException("connection closed during DATA");
            if (line.length == 1 && line[0] == '.') return buffer.toByteArray();
            int offset = line.length > 0 && line[0] == '.' ? 1 : 0;
            buffer.write(line, offset, line.length - offset);
            buffer.write('\r');
            buffer.write('\n');
            if (buffer.size() > max) throw new TooLargeException();
        }
    }

    private byte[] withEnvelopeHeaders(byte[] raw, String recipient) throws IOException {
        String from = fromAddress == null ? "" : sanitize(fromAddress);
        String helo = heloName == null ? "unknown" : sanitize(heloName);
        String clientIp = socket.getInetAddress() == null ? "unknown" : socket.getInetAddress().getHostAddress();
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC));
        String received = "Received: from " + helo + " ([" + clientIp + "]) by "
                + sanitize(properties.getSmtp().getHostname()) + " with ESMTP id "
                + UUID.randomUUID() + " for <" + sanitize(recipient) + ">; " + date + "\r\n";
        String returnPath = "Return-Path: <" + from + ">\r\n";
        ByteArrayOutputStream output = new ByteArrayOutputStream(raw.length + received.length()
                + returnPath.length());
        output.write(received.getBytes(StandardCharsets.UTF_8));
        output.write(returnPath.getBytes(StandardCharsets.UTF_8));
        output.write(raw);
        return output.toByteArray();
    }

    private static String sanitize(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]", "").trim();
    }

    private void drainData() throws IOException {
        long deadline = System.currentTimeMillis() + 5000;
        long drained = 0;
        int previousTimeout = socket.getSoTimeout();
        try {
            socket.setSoTimeout(Math.min(previousTimeout, 5000));
            while (true) {
                if (System.currentTimeMillis() > deadline
                        || drained > properties.getMaxMessageBytes() + 65536) {
                    socket.close();
                    return;
                }
                byte[] line;
                try {
                    line = readLine(input, 4096);
                } catch (TooLargeException ex) {
                    drained += discardLine();
                    continue;
                }
                if (line == null) return;
                drained += line.length + 2;
                if (line.length == 1 && line[0] == '.') return;
            }
        } catch (java.net.SocketTimeoutException ex) {
            socket.close();
        } finally {
            if (!socket.isClosed()) socket.setSoTimeout(previousTimeout);
        }
    }

    private long discardLine() throws IOException {
        long drained = 0;
        int value;
        while ((value = input.read()) >= 0 && value != '\n') {
            drained++;
            if (drained > 65536) {
                socket.close();
                return drained;
            }
        }
        return drained;
    }

    private void reset() throws IOException {
        resetState();
        write("250 2.0.0 Ok");
    }

    private void resetState() {
        hasMailFrom = false;
        fromAddress = null;
        recipients.clear();
    }

    private void write(String line) throws IOException {
        output.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    private static String unwrap(String path) {
        String value = path.trim();
        if (value.startsWith("<")) {
            int end = value.indexOf('>');
            if (end >= 0) value = value.substring(1, end);
        }
        return value.trim();
    }

    private static boolean plausibleAddress(String value) {
        if (value.length() > 512 || value.contains("\r") || value.contains("\n")) return false;
        int at = value.lastIndexOf('@');
        return at > 0 && at < value.length() - 1;
    }

    private static byte[] readLine(InputStream input, int max) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        while (true) {
            int value = input.read();
            if (value < 0) {
                if (buffer.size() == 0) return null;
                throw new IncompleteLineException();
            }
            if (value == '\n') return stripCr(buffer.toByteArray());
            if (buffer.size() >= max) throw new TooLargeException();
            buffer.write(value);
        }
    }

    private static byte[] stripCr(byte[] value) {
        if (value.length > 0 && value[value.length - 1] == '\r') {
            byte[] result = new byte[value.length - 1];
            System.arraycopy(value, 0, result, 0, result.length);
            return result;
        }
        return value;
    }

    private static final class Reject extends RuntimeException {
        private final int code;

        private Reject(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static final class TooLargeException extends RuntimeException {
    }

    private static final class IncompleteLineException extends IOException {
        private IncompleteLineException() {
            super("connection closed before a complete CRLF line");
        }
    }
}
