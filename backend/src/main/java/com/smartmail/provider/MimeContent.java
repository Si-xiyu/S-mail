package com.smartmail.provider;

import jakarta.mail.Address;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

final class MimeContent {
    record File(String name, String type, byte[] data) {}

    final MimeMessage message;
    final List<File> files = new ArrayList<>();
    String plain;
    String html;
    private final String messageId;

    private final int maxTextChars;
    private final int maxFileBytes;
    private final int maxFiles;

    MimeContent(byte[] raw) throws Exception {
        this(raw, 16000, 10_000_000, 100);
    }

    /**
     * 发信场景使用更大的上限：正文必须完整提交给 Server，附件由 Server 再按自身上限校验。
     */
    MimeContent(byte[] raw, int maxTextChars, int maxFileBytes, int maxFiles) throws Exception {
        this.maxTextChars = maxTextChars;
        this.maxFileBytes = maxFileBytes;
        this.maxFiles = maxFiles;
        message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
        messageId = messageId(message.getMessageID());
        parse(message, 0);
        if (plain == null && html != null) plain = html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    String messageId() {
        return messageId;
    }

    static String messageId(String header) {
        if (header == null) return null;
        String id = header.trim();
        if (id.length() > 512 || !id.matches("<[^<>\\s]+>")) return null;
        return id;
    }

    String replyTo() {
        try {
            if (message.getHeader("Reply-To", null) == null) return null;
            Address[] targets = message.getReplyTo();
            if (targets != null && targets.length == 1 && targets[0] instanceof InternetAddress email && !email.isGroup()) {
                email.validate();
                String address = email.getAddress();
                if (address.length() <= 128) return address;
            }
        } catch (jakarta.mail.MessagingException ignored) {
            // An invalid reply address must not block syncing the rest of the message.
        }
        return null;
    }

    static String address(Address address) {
        return address instanceof InternetAddress email ? email.getAddress() : address.toString();
    }

    static String cap(String value, int max) {
        if (value == null || value.length() <= max) return value;
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }

    private void parse(Part part, int depth) throws Exception {
        if (depth > 20 || files.size() >= maxFiles) return;
        String filename = part.getFileName();
        if (filename != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            String name = filename == null ? "attachment" : MimeUtility.decodeText(filename);
            name = name.replaceAll("[\\p{Cntrl}/\\\\]", "_");
            try (var stream = part.getInputStream()) {
                byte[] data = stream.readNBytes(maxFileBytes + 1);
                if (data.length <= maxFileBytes) {
                    files.add(new File(cap(name, 255), new ContentType(part.getContentType()).getBaseType(), data));
                }
            }
        } else if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) parse(multipart.getBodyPart(i), depth + 1);
        } else if (part.isMimeType("text/plain") && part.getContent() instanceof String text && plain == null) {
            plain = cap(text, maxTextChars);
        } else if (part.isMimeType("text/html") && part.getContent() instanceof String text && html == null) {
            html = cap(text, maxTextChars);
        }
    }
}
