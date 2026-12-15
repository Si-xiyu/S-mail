package com.smartmail.server.service;

import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.MailAddress;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

@Component
public class MailParser {
    private static final Logger log = LoggerFactory.getLogger(MailParser.class);
    private static final int MAX_BODY_CHARS = 2_000_000;
    private static final int MAX_ADDRESSES = 200;
    private static final int MAX_MIME_DEPTH = 20;

    private final NativeServerProperties properties;
    private final Session session;

    public MailParser(NativeServerProperties properties) {
        this.properties = properties;
        Properties props = new Properties();
        props.setProperty("mail.mime.decodetext.strict", "false");
        props.setProperty("mail.mime.address.strict", "false");
        props.setProperty("mail.mime.base64.ignoreerrors", "true");
        props.setProperty("mail.mime.charset", "UTF-8");
        this.session = Session.getInstance(props);
    }

    public ParsedMail parse(byte[] raw) {
        MimeMessage message;
        try {
            message = new MimeMessage(session, new ByteArrayInputStream(raw));
        } catch (Exception ex) {
            log.warn("Could not parse inbound message as MIME; storing raw only: {}", ex.getMessage());
            return new ParsedMail(null, new MailAddress("(unknown)", null), List.of(), List.of(),
                    "(无法解析的邮件)", "", "", List.of(), false);
        }
        String messageId = safe(() -> cap(message.getMessageID(), 998), null);
        MailAddress from = safe(() -> first(message.getFrom()), new MailAddress("(unknown)", null));
        List<MailAddress> to = safe(() -> addresses(message.getRecipients(Message.RecipientType.TO)),
                List.of());
        List<MailAddress> cc = safe(() -> addresses(message.getRecipients(Message.RecipientType.CC)),
                List.of());
        String subject = safe(() -> cap(message.getSubject(), 998), null);
        Collector collector = new Collector();
        try {
            collect(message, collector, 0);
        } catch (Exception ex) {
            log.warn("Could not fully parse inbound MIME body; keeping parsed metadata: {}", ex.getMessage());
        }
        return new ParsedMail(messageId, from, to, cc, subject,
                cap(collector.text.toString(), MAX_BODY_CHARS),
                cap(collector.html.toString(), MAX_BODY_CHARS),
                collector.attachments, collector.droppedAttachments);
    }

    private static <T> T safe(Field<T> field, T fallback) {
        try {
            return field.get();
        } catch (Exception ex) {
            return fallback;
        }
    }

    private interface Field<T> {
        T get() throws Exception;
    }

    private void collect(Part part, Collector collector, int depth) throws Exception {
        if (depth > MAX_MIME_DEPTH) {
            log.warn("Skipping MIME part deeper than {} levels", MAX_MIME_DEPTH);
            return;
        }
        String disposition = part.getDisposition();
        String filename = decodedFilename(part.getFileName());
        String contentType = cap(part.getContentType(), 255);
        String contentId = contentId(part);
        boolean isMultipart = part.isMimeType("multipart/*");
        boolean isText = part.isMimeType("text/plain") || part.isMimeType("text/html");
        boolean explicitlyAttached = Part.ATTACHMENT.equalsIgnoreCase(disposition);
        boolean namedPart = filename != null && (depth > 0 || !isText);

        if (isMultipart) {
            Object content = part.getContent();
            if (content instanceof Multipart multipart) {
                for (int i = 0; i < multipart.getCount(); i++) {
                    collect(multipart.getBodyPart(i), collector, depth + 1);
                }
            }
            return;
        }
        if (explicitlyAttached || namedPart) {
            boolean inline = Part.INLINE.equalsIgnoreCase(disposition) || contentId != null;
            addAttachment(collector, filename == null ? defaultName(contentType) : filename,
                    contentType, read(part), inline, contentId);
            return;
        }
        if (part.isMimeType("message/rfc822")) {
            Object content = part.getContent();
            if (content instanceof Part nested) {
                collect(nested, collector, depth + 1);
            } else {
                addAttachment(collector, filename == null ? "forwarded.eml" : filename,
                        "message/rfc822", read(part), true, contentId);
            }
            return;
        }
        if (isText) {
            String text = text(part);
            if (part.isMimeType("text/html")) {
                append(collector.html, text);
            } else {
                append(collector.text, text);
            }
            return;
        }
        // Leaf parts with a Content-ID (inline images) and other unnamed binary parts are kept as attachments.
        if (contentId != null || part.isMimeType("image/*") || part.isMimeType("application/*")) {
            addAttachment(collector, filename == null ? defaultName(contentType) : filename,
                    contentType, read(part), contentId != null, contentId);
        }
    }

    private void addAttachment(Collector collector, String filename, String contentType, byte[] data,
                               boolean inline, String contentId) {
        if (data.length == 0) return;
        if (collector.attachments.size() >= properties.getMaxAttachments()) {
            collector.droppedAttachments = true;
            log.warn("Dropping attachment beyond configured maximum: {}", filename);
            return;
        }
        collector.attachments.add(new ParsedAttachment(safeFilename(filename), contentType, data, inline, contentId));
    }

    private static String text(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof String value) return value;
        try (InputStream in = part.getInputStream()) {
            return new String(in.readNBytes(MAX_BODY_CHARS + 1), StandardCharsets.UTF_8);
        }
    }

    private static byte[] read(Part part) throws Exception {
        try (InputStream in = part.getInputStream()) {
            return in.readNBytes((int) Math.min(Integer.MAX_VALUE, 50L * 1024 * 1024));
        }
    }

    private static void append(StringBuilder builder, String text) {
        if (builder.length() >= MAX_BODY_CHARS) return;
        int remaining = MAX_BODY_CHARS - builder.length();
        builder.append(text.length() <= remaining ? text : text.substring(0, remaining));
    }

    private static String contentId(Part part) {
        try {
            String[] headers = part.getHeader("Content-ID");
            if (headers == null || headers.length == 0) return null;
            String id = headers[0].trim();
            if (id.startsWith("<") && id.endsWith(">")) id = id.substring(1, id.length() - 1);
            return cap(id, 255);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String decodedFilename(String filename) {
        if (filename == null) return null;
        try {
            return safeFilename(MimeUtility.decodeText(filename));
        } catch (Exception ex) {
            return safeFilename(filename);
        }
    }

    private static String safeFilename(String filename) {
        if (filename == null || filename.isBlank()) return "attachment";
        String value = filename.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) value = value.substring(slash + 1);
        value = value.replaceAll("[\\r\\n\\t]", "_").trim();
        if (value.isEmpty()) value = "attachment";
        return cap(value, 255);
    }

    private static String defaultName(String contentType) {
        String type = contentType == null ? "bin" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("pdf")) return "attachment.pdf";
        if (type.contains("image/png")) return "image.png";
        if (type.contains("image/jpeg")) return "image.jpg";
        if (type.contains("text/")) return "attachment.txt";
        return "attachment.bin";
    }

    private static MailAddress first(Address[] addresses) {
        if (addresses == null || addresses.length == 0) return new MailAddress("(unknown)", null);
        return address(addresses[0]);
    }

    private static List<MailAddress> addresses(Address[] addresses) {
        if (addresses == null) return List.of();
        List<MailAddress> result = new ArrayList<>();
        for (Address address : addresses) {
            if (result.size() >= MAX_ADDRESSES) break;
            result.add(address(address));
        }
        return result;
    }

    private static MailAddress address(Address address) {
        if (address instanceof InternetAddress internet) {
            String email = internet.getAddress();
            if (email == null || email.isBlank()) email = internet.toUnicodeString();
            return new MailAddress(cap(email, 512), cap(internet.getPersonal(), 255));
        }
        return new MailAddress(cap(address.toString(), 512), null);
    }

    private static String cap(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static final class Collector {
        private final StringBuilder text = new StringBuilder();
        private final StringBuilder html = new StringBuilder();
        private final List<ParsedAttachment> attachments = new ArrayList<>();
        private boolean droppedAttachments;
    }

    public record ParsedMail(String rfcMessageId, MailAddress from, List<MailAddress> to, List<MailAddress> cc,
                             String subject, String text, String html, List<ParsedAttachment> attachments,
                             boolean droppedAttachments) {
    }

    public record ParsedAttachment(String filename, String contentType, byte[] data, boolean inline,
                                   String contentId) {
    }
}
