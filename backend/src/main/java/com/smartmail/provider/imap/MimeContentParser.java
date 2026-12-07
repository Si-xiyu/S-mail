package com.smartmail.provider.imap;

import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Flags;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class MimeContentParser {

    private static final Charset GB18030 = Charset.forName("GB18030");

    public record ParsedAttachment(String filename, String mimeType, byte[] data) {}

    public record ParsedMimeMessage(
            long uid,
            String rfcMessageId,
            String inReplyTo,
            List<String> references,
            String senderEmail,
            List<String> to,
            List<String> cc,
            String subject,
            String contentText,
            String contentHtml,
            LocalDateTime sentAt,
            LocalDateTime receivedAt,
            boolean read,
            boolean starred,
            List<ParsedAttachment> attachments
    ) {}

    private MimeContentParser() {
    }

    public static ParsedMimeMessage parse(Message message, long uid) throws MessagingException, IOException {
        String rfcMessageId = firstHeader(message, "Message-ID");
        String inReplyTo = firstHeader(message, "In-Reply-To");
        List<String> references = parseMessageIdList(firstHeader(message, "References"));
        String senderEmail = extractFirstAddress(message.getFrom());
        if (senderEmail == null || senderEmail.isBlank()) {
            senderEmail = "unknown@unknown.local";
        }

        List<String> to = extractAddresses(message.getRecipients(Message.RecipientType.TO));
        List<String> cc = extractAddresses(message.getRecipients(Message.RecipientType.CC));

        String rawSubject = message.getSubject();
        String subject = decodeSubject(rawSubject);
        if (subject.isBlank()) {
            subject = "(无主题)";
        }

        Date sentDate = message.getSentDate();
        Date receivedDate = message.getReceivedDate();
        LocalDateTime sentAt = toLocalDateTime(sentDate != null ? sentDate : receivedDate);
        LocalDateTime receivedAt = toLocalDateTime(receivedDate != null ? receivedDate : sentDate);

        boolean read = message.isSet(Flags.Flag.SEEN);
        boolean starred = message.isSet(Flags.Flag.FLAGGED);

        StringBuilder plainBuilder = new StringBuilder();
        StringBuilder htmlBuilder = new StringBuilder();
        List<ParsedAttachment> attachments = new ArrayList<>();

        extractPart(message, plainBuilder, htmlBuilder, attachments, 0);

        String contentHtml = htmlBuilder.length() > 0 ? htmlBuilder.toString().trim() : null;
        String contentText = plainBuilder.toString().trim();
        if (contentText.isEmpty() && contentHtml != null) {
            contentText = stripHtml(contentHtml);
        }

        return new ParsedMimeMessage(
                uid,
                normalizeMessageId(rfcMessageId),
                normalizeMessageId(inReplyTo),
                references,
                senderEmail.toLowerCase(Locale.ROOT),
                to,
                cc,
                truncate(subject, 250),
                contentText,
                contentHtml,
                sentAt,
                receivedAt,
                read,
                starred,
                attachments
        );
    }

    private static void extractPart(
            Part part,
            StringBuilder plainBuilder,
            StringBuilder htmlBuilder,
            List<ParsedAttachment> attachments,
            int depth
    ) throws MessagingException, IOException {
        if (depth > 16) {
            return;
        }
        String disposition = part.getDisposition();
        boolean explicitAttachment = Part.ATTACHMENT.equalsIgnoreCase(disposition);

        if (part.isMimeType("multipart/*")) {
            Object content = safeGetContent(part);
            if (content instanceof Multipart multipart) {
                int count = multipart.getCount();
                for (int i = 0; i < count; i++) {
                    BodyPart bodyPart = multipart.getBodyPart(i);
                    extractPart(bodyPart, plainBuilder, htmlBuilder, attachments, depth + 1);
                }
            }
            return;
        }

        if (part.isMimeType("message/rfc822")) {
            Object nested = safeGetContent(part);
            if (nested instanceof Part nestedPart) {
                extractPart(nestedPart, plainBuilder, htmlBuilder, attachments, depth + 1);
            }
            return;
        }

        String rawFileName = part.getFileName();
        String decodedFileName = decodeTextSafe(rawFileName);
        boolean isInlineImage = Part.INLINE.equalsIgnoreCase(disposition)
                && part.getContentType() != null
                && !part.isMimeType("text/*");

        if (explicitAttachment || (decodedFileName != null && !decodedFileName.isBlank() && !part.isMimeType("text/*")) || isInlineImage) {
            byte[] bytes = readAllBytes(part.getInputStream());
            if (bytes.length > 0) {
                String mimeType = baseMimeType(part.getContentType());
                String name = (decodedFileName != null && !decodedFileName.isBlank())
                        ? decodedFileName
                        : "attachment.bin";
                attachments.add(new ParsedAttachment(name, mimeType, bytes));
            }
            return;
        }

        if (part.isMimeType("text/plain")) {
            String text = readTextPart(part);
            if (!text.isBlank()) {
                if (plainBuilder.length() > 0) {
                    plainBuilder.append('\n');
                }
                plainBuilder.append(text);
            }
        } else if (part.isMimeType("text/html")) {
            String html = readTextPart(part);
            if (!html.isBlank()) {
                if (htmlBuilder.length() > 0) {
                    htmlBuilder.append('\n');
                }
                htmlBuilder.append(html);
            }
        }
    }

    private static Object safeGetContent(Part part) throws MessagingException, IOException {
        try {
            return part.getContent();
        } catch (UnsupportedEncodingException ex) {
            return null;
        }
    }

    private static String readTextPart(Part part) throws MessagingException, IOException {
        try {
            Object content = part.getContent();
            if (content instanceof String s) {
                return s;
            }
        } catch (UnsupportedEncodingException ignored) {
            // Fall back to raw stream decoding with GB18030 / UTF-8 below.
        }
        byte[] bytes = readAllBytes(part.getInputStream());
        Charset charset = resolveCharset(part.getContentType());
        return new String(bytes, charset);
    }

    private static Charset resolveCharset(String contentTypeHeader) {
        try {
            if (contentTypeHeader != null) {
                ContentType ct = new ContentType(contentTypeHeader);
                String cs = ct.getParameter("charset");
                if (cs != null && !cs.isBlank()) {
                    String upper = cs.trim().toUpperCase(Locale.ROOT);
                    if ("GB2312".equals(upper) || "GBK".equals(upper) || "GB18030".equals(upper)) {
                        return GB18030;
                    }
                    return Charset.forName(cs.trim());
                }
            }
        } catch (Exception ignored) {
        }
        return StandardCharsets.UTF_8;
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        if (is == null) {
            return new byte[0];
        }
        try (InputStream input = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String baseMimeType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "application/octet-stream";
        }
        int semi = contentType.indexOf(';');
        String base = semi >= 0 ? contentType.substring(0, semi) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractFirstAddress(Address[] addresses) {
        List<String> list = extractAddresses(addresses);
        return list.isEmpty() ? null : list.get(0);
    }

    private static List<String> extractAddresses(Address[] addresses) {
        List<String> result = new ArrayList<>();
        if (addresses == null) {
            return result;
        }
        for (Address addr : addresses) {
            if (addr instanceof InternetAddress ia && ia.getAddress() != null && !ia.getAddress().isBlank()) {
                result.add(ia.getAddress().trim().toLowerCase(Locale.ROOT));
            } else if (addr != null && !addr.toString().isBlank()) {
                result.add(addr.toString().trim().toLowerCase(Locale.ROOT));
            }
        }
        return result;
    }

    private static String firstHeader(Message message, String name) throws MessagingException {
        if (message instanceof MimeMessage mime) {
            String header = mime.getHeader(name, null);
            return header == null ? null : header.trim();
        }
        String[] headers = message.getHeader(name);
        return headers != null && headers.length > 0 ? headers[0].trim() : null;
    }

    private static List<String> parseMessageIdList(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return list;
        }
        for (String token : raw.trim().split("\\s+")) {
            String normalized = normalizeMessageId(token);
            if (normalized != null) {
                list.add(normalized);
            }
        }
        return list;
    }

    public static String normalizeMessageId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 255) {
            trimmed = trimmed.substring(0, 255);
        }
        return trimmed;
    }

    private static String decodeSubject(String raw) {
        if (raw == null) {
            return "";
        }
        return decodeTextSafe(raw).trim();
    }

    private static String decodeTextSafe(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return MimeUtility.decodeText(raw);
        } catch (UnsupportedEncodingException ex) {
            return raw;
        }
    }

    private static LocalDateTime toLocalDateTime(Date date) {
        if (date == null) {
            return LocalDateTime.now();
        }
        return LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault());
    }

    private static String stripHtml(String html) {
        return html
                .replaceAll("(?is)<style.*?>.*?</style>", " ")
                .replaceAll("(?is)<script.*?>.*?</script>", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("&nbsp;", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String truncate(String s, int maxLen) {
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }
}
