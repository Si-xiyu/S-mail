package com.smartmail.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.api.ApiException;
import com.smartmail.server.api.SubmissionDtos;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.domain.Submission;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.storage.MessageStorage;
import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

@Service
public class OutboundSubmissionService {
    private static final Logger log = LoggerFactory.getLogger(OutboundSubmissionService.class);
    private static final int MAX_RECIPIENTS = 100;

    private final MailboxService mailboxes;
    private final NativeMailRepository repository;
    private final MessageStorage storage;
    private final ObjectMapper objectMapper;
    private final NativeServerProperties properties;
    private final TransactionTemplate transactions;

    public OutboundSubmissionService(MailboxService mailboxes, NativeMailRepository repository,
                                     MessageStorage storage, ObjectMapper objectMapper,
                                     NativeServerProperties properties, TransactionTemplate transactions) {
        this.mailboxes = mailboxes;
        this.repository = repository;
        this.storage = storage;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.transactions = transactions;
    }

    public SubmissionDtos.SubmissionResponse submit(String mailboxId, String idempotencyKey,
                                                    SubmissionDtos.SubmitRequest request) {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        String key = normalizeIdempotencyKey(idempotencyKey);
        if (key != null) {
            var existing = repository.findSubmissionByKey(mailbox.id(), key);
            if (existing.isPresent()) return response(existing.get());
        }

        List<String> to = recipients(request.to(), "to");
        List<String> cc = recipients(request.cc(), "cc");
        List<String> bcc = recipients(request.bcc(), "bcc");
        List<String> all = new ArrayList<>(new java.util.LinkedHashSet<>(
                java.util.stream.Stream.of(to, cc, bcc).flatMap(List::stream).toList()));
        if (to.isEmpty()) throw new ApiException(400, "INVALID_RECIPIENT", "at least one To recipient is required");
        if (all.size() > MAX_RECIPIENTS) {
            throw new ApiException(400, "INVALID_RECIPIENT", "too many recipients");
        }

        if (request.subject() != null
                && (request.subject().contains("\r") || request.subject().contains("\n"))) {
            throw new ApiException(400, "VALIDATION_ERROR", "subject contains a newline");
        }
        if (request.subject() != null && request.subject().length() > 998) {
            throw new ApiException(400, "VALIDATION_ERROR", "subject must be at most 998 characters");
        }
        String messageId = "<" + UUID.randomUUID() + "@" + mailboxes.domain() + ">";
        byte[] raw = buildMessage(mailbox, messageId, to, cc, bcc, request);
        if (raw.length > properties.getMaxMessageBytes()) {
            throw new ApiException(413, "MESSAGE_TOO_LARGE", "message exceeds configured maximum size");
        }

        String submissionId = UUID.randomUUID().toString();
        String rawPath = null;
        try {
            rawPath = storage.writeOutboundRaw(mailbox.id(), submissionId, raw);
            long now = System.currentTimeMillis();
            Submission submission = new Submission(submissionId, mailbox.id(), key, messageId,
                    mailbox.address(), objectMapper.writeValueAsString(all), request.subject(),
                    rawPath, "QUEUED", 0, null, now, now, now, null);
            Submission stored = transactions.execute(status -> {
                var current = repository.lockMailbox(mailbox.id());
                if (current.isEmpty() || !current.get().active()) {
                    throw new ApiException(410, "MAILBOX_DELETED", "mailbox has been permanently deleted");
                }
                if (key != null) {
                    var raced = repository.findSubmissionByKey(mailbox.id(), key);
                    if (raced.isPresent()) return raced.get();
                }
                repository.insertSubmission(submission);
                repository.insertSubmissionRecipients(submission.id(), all);
                return submission;
            });
            if (stored != null && !stored.id().equals(submissionId)) {
                cleanup(rawPath);
                return response(stored);
            }
            return response(submission);
        } catch (DataIntegrityViolationException conflict) {
            cleanup(rawPath);
            if (key != null) {
                var existing = repository.findSubmissionByKey(mailbox.id(), key);
                if (existing.isPresent()) return response(existing.get());
            }
            throw new ApiException(400, "VALIDATION_ERROR", "submission violates a field constraint");
        } catch (IOException ex) {
            cleanup(rawPath);
            throw new ApiException(500, "INTERNAL_ERROR", "cannot store outbound message");
        } catch (RuntimeException ex) {
            cleanup(rawPath);
            throw ex;
        }
    }

    private void cleanup(String rawPath) {
        if (rawPath == null) return;
        try {
            storage.delete(rawPath);
        } catch (RuntimeException ignored) {
        }
    }

    public SubmissionDtos.SubmissionResponse get(String mailboxId, String submissionId) {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        Submission submission = repository.findSubmission(submissionId)
                .filter(row -> mailbox.id().equals(row.mailboxId()))
                .orElseThrow(() -> new ApiException(404, "SUBMISSION_NOT_FOUND", "submission not found"));
        return response(submission);
    }

    public SubmissionDtos.SubmissionListResponse list(String mailboxId, int limit, int offset) {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        int safeLimit = Math.max(1, Math.min(100, limit));
        int safeOffset = Math.max(0, offset);
        List<SubmissionDtos.SubmissionResponse> items = repository
                .listSubmissions(mailbox.id(), safeLimit, safeOffset).stream()
                .map(this::response).toList();
        return new SubmissionDtos.SubmissionListResponse(items, safeLimit, safeOffset);
    }

    private byte[] buildMessage(Mailbox mailbox, String messageId, List<String> to, List<String> cc,
                                List<String> bcc, SubmissionDtos.SubmitRequest request) {
        try {
            Session session = Session.getInstance(mimeProperties());
            MimeMessage message = new MimeMessage(session);
            String displayName = mailbox.displayName();
            InternetAddress from = displayName == null || displayName.isBlank()
                    ? new InternetAddress(mailbox.address())
                    : new InternetAddress(mailbox.address(), displayName, "UTF-8");
            message.setFrom(from);
            setRecipients(message, Message.RecipientType.TO, to);
            setRecipients(message, Message.RecipientType.CC, cc);
            setRecipients(message, Message.RecipientType.BCC, bcc);
            message.setSubject(request.subject() == null ? "" : request.subject(), "UTF-8");
            message.setSentDate(new Date());
            message.setHeader("Message-ID", messageId);
            if (request.inReplyTo() != null && !request.inReplyTo().isBlank()) {
                message.setHeader("In-Reply-To", headerValue(request.inReplyTo()));
            }
            if (request.references() != null && !request.references().isEmpty()) {
                String references = request.references().stream()
                        .filter(value -> value != null && !value.isBlank())
                        .map(OutboundSubmissionService::headerValue)
                        .reduce((a, b) -> a + " " + b).orElse("");
                if (!references.isEmpty()) message.setHeader("References", references);
            }

            MimeBodyPart body = bodyPart(request);
            List<SubmissionDtos.AttachmentInput> attachments = request.attachments() == null
                    ? List.of() : request.attachments();
            if (attachments.size() > properties.getMaxAttachments()) {
                throw new ApiException(400, "VALIDATION_ERROR", "too many attachments");
            }
            long totalAttachmentBytes = 0;
            List<MimeBodyPart> parts = new ArrayList<>();
            for (SubmissionDtos.AttachmentInput input : attachments) {
                if (input == null) {
                    throw new ApiException(400, "VALIDATION_ERROR", "attachment entries must not be null");
                }
                byte[] data;
                try {
                    String encoded = input.contentBase64().replaceAll("\\s", "");
                    if (!encoded.matches("[A-Za-z0-9+/=]+")) {
                        throw new IllegalArgumentException("invalid base64 characters");
                    }
                    data = Base64.getDecoder().decode(encoded);
                } catch (IllegalArgumentException ex) {
                    throw new ApiException(400, "VALIDATION_ERROR", "attachment is not valid base64");
                }
                totalAttachmentBytes += data.length;
                if (totalAttachmentBytes > properties.getMaxMessageBytes()) {
                    throw new ApiException(413, "MESSAGE_TOO_LARGE", "attachments exceed maximum message size");
                }
                MimeBodyPart attachment = new MimeBodyPart();
                String contentType = input.contentType() == null || input.contentType().isBlank()
                        ? "application/octet-stream" : input.contentType();
                if (contentType.contains("\r") || contentType.contains("\n")) {
                    throw new ApiException(400, "VALIDATION_ERROR", "attachment contentType is invalid");
                }
                attachment.setDataHandler(new DataHandler(new ByteArrayDataSource(data, contentType)));
                attachment.setFileName(safeFilename(input.filename()));
                parts.add(attachment);
            }

            if (parts.isEmpty()) {
                if (request.html() == null || request.html().isBlank()) {
                    message.setText(request.text() == null ? "" : request.text(), "UTF-8");
                } else {
                    MimeMultipart alternative = new MimeMultipart("alternative");
                    MimeBodyPart textPart = new MimeBodyPart();
                    textPart.setText(request.text() == null ? "" : request.text(), "UTF-8");
                    alternative.addBodyPart(textPart);
                    MimeBodyPart htmlPart = new MimeBodyPart();
                    htmlPart.setContent(request.html(), "text/html; charset=UTF-8");
                    alternative.addBodyPart(htmlPart);
                    message.setContent(alternative);
                }
            } else {
                MimeMultipart mixed = new MimeMultipart("mixed");
                mixed.addBodyPart(body);
                for (MimeBodyPart part : parts) mixed.addBodyPart(part);
                message.setContent(mixed);
            }
            message.saveChanges();
            // Keep the header identical to the value returned to Core and stored on the submission.
            message.setHeader("Message-ID", messageId);
            // Bcc belongs in the envelope, never in the transmitted headers.
            message.removeHeader("Bcc");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            message.writeTo(out);
            return out.toByteArray();
        } catch (MessagingException | IOException ex) {
            log.error("Cannot build outbound message", ex);
            throw new ApiException(500, "INTERNAL_ERROR", "cannot build outbound message");
        }
    }

    private MimeBodyPart bodyPart(SubmissionDtos.SubmitRequest request) throws MessagingException {
        String text = request.text() == null ? "" : request.text();
        String html = request.html();
        MimeBodyPart part = new MimeBodyPart();
        if (html == null || html.isBlank()) {
            part.setText(text, "UTF-8");
            return part;
        }
        MimeMultipart alternative = new MimeMultipart("alternative");
        MimeBodyPart textPart = new MimeBodyPart();
        textPart.setText(text, "UTF-8");
        alternative.addBodyPart(textPart);
        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent(html, "text/html; charset=UTF-8");
        alternative.addBodyPart(htmlPart);
        part.setContent(alternative);
        return part;
    }

    private void setRecipients(MimeMessage message, Message.RecipientType type, List<String> values)
            throws MessagingException {
        for (String value : values) {
            message.addRecipient(type, new InternetAddress(value));
        }
    }

    private List<String> recipients(List<String> values, String field) {
        if (values == null) return List.of();
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (value == null || value.isBlank()) continue;
            String trimmed = value.trim();
            if (trimmed.contains("\r") || trimmed.contains("\n")) {
                throw new ApiException(400, "INVALID_RECIPIENT", field + " contains an invalid address");
            }
            try {
                InternetAddress address = new InternetAddress(trimmed, true);
                address.validate();
                if (address.isGroup() || address.getAddress() == null
                        || address.getAddress().contains(",")) {
                    throw new IllegalArgumentException("group recipients are not supported");
                }
                result.add(address.getAddress());
            } catch (Exception ex) {
                throw new ApiException(400, "INVALID_RECIPIENT", field + " contains an invalid address");
            }
        }
        return result;
    }

    private String normalizeIdempotencyKey(String value) {
        if (value == null || value.isBlank()) return null;
        String key = value.trim();
        if (key.length() > 128) {
            throw new ApiException(400, "VALIDATION_ERROR", "Idempotency-Key must be at most 128 characters");
        }
        return key;
    }

    private SubmissionDtos.SubmissionResponse response(Submission submission) {
        List<SubmissionDtos.RecipientResult> results = repository.listSubmissionRecipients(submission.id())
                .stream().map(row -> new SubmissionDtos.RecipientResult(row.address(), row.status(),
                        row.lastError())).toList();
        return SubmissionDtos.SubmissionResponse.from(submission, recipientList(submission.recipientsJson()),
                results);
    }

    private List<String> recipientList(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (IOException ex) {
            return List.of();
        }
    }

    private static String headerValue(String value) {
        if (value.contains("\r") || value.contains("\n")) {
            throw new ApiException(400, "VALIDATION_ERROR", "header value contains a newline");
        }
        return value.trim();
    }

    private static String safeFilename(String filename) {
        String value = filename == null ? "attachment" : filename.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) value = value.substring(slash + 1);
        value = value.replaceAll("[\\r\\n\\t]", "_").trim();
        if (value.isEmpty()) value = "attachment";
        return value.length() <= 255 ? value : value.substring(0, 255);
    }

    private static Properties mimeProperties() {
        Properties props = new Properties();
        props.setProperty("mail.mime.encodefilename", "true");
        props.setProperty("mail.mime.charset", "UTF-8");
        return props;
    }

    public static String domainOf(String address) {
        int at = address.lastIndexOf('@');
        return at < 0 ? address.toLowerCase(Locale.ROOT) : address.substring(at + 1).toLowerCase(Locale.ROOT);
    }
}
