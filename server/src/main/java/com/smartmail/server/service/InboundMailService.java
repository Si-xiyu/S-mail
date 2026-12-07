package com.smartmail.server.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.domain.StoredAttachment;
import com.smartmail.server.domain.StoredMessage;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.storage.MessageStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class InboundMailService {
    private static final Logger log = LoggerFactory.getLogger(InboundMailService.class);

    private final NativeMailRepository repository;
    private final MessageStorage storage;
    private final MailParser parser;
    private final ObjectMapper objectMapper;
    private final NativeServerProperties properties;
    private final TransactionTemplate transactions;

    public InboundMailService(NativeMailRepository repository, MessageStorage storage, MailParser parser,
                              ObjectMapper objectMapper, NativeServerProperties properties,
                              TransactionTemplate transactions) {
        this.repository = repository;
        this.storage = storage;
        this.parser = parser;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.transactions = transactions;
    }

    public Delivery deliver(Mailbox mailbox, byte[] raw) {
        return deliverAll(List.of(mailbox), List.of(raw), raw).get(0);
    }

    /**
     * Stores one SMTP transaction for all envelope recipients atomically. Files are written first,
     * then every mailbox row is locked and checked, and all rows are inserted in one transaction;
     * any inactive recipient rolls back the complete set and returns a temporary SMTP failure.
     */
    public List<Delivery> deliverAll(List<Mailbox> mailboxes, List<byte[]> raws) {
        if (raws.isEmpty()) return List.of();
        return deliverAll(mailboxes, raws, raws.get(0));
    }

    public List<Delivery> deliverAll(List<Mailbox> mailboxes, List<byte[]> raws, byte[] dedupeRaw) {
        if (mailboxes.size() != raws.size()) {
            throw new IllegalArgumentException("mailbox and raw message counts differ");
        }
        Map<String, Delivery> results = new LinkedHashMap<>();
        List<Pending> pending = new ArrayList<>();
        List<String> writtenPaths = new ArrayList<>();
        try {
            for (int i = 0; i < mailboxes.size(); i++) {
                Mailbox mailbox = mailboxes.get(i);
                byte[] raw = raws.get(i);
                if (dedupeRaw.length > properties.getMaxMessageBytes()) {
                    throw new MessageTooLargeException();
                }
                MailParser.ParsedMail parsed = parser.parse(raw);
                if (parsed.droppedAttachments()) {
                    throw new AttachmentLimitExceeded();
                }
                String dedupeKey = dedupeKey(parsed.rfcMessageId(), dedupeRaw);
                var existing = repository.findMessageByDedupe(mailbox.id(), dedupeKey);
                if (existing.isPresent()) {
                    results.put(mailbox.id(), new Delivery(existing.get().id(), true));
                    continue;
                }
                String messageId = UUID.randomUUID().toString();
                long now = System.currentTimeMillis();
                int pathStart = writtenPaths.size();
                String rawPath = storage.writeInboundRaw(mailbox.id(), messageId, raw);
                writtenPaths.add(rawPath);
                List<StoredAttachment> attachments = new ArrayList<>();
                for (MailParser.ParsedAttachment parsedAttachment : parsed.attachments()) {
                    String attachmentId = UUID.randomUUID().toString();
                    String attachmentPath = storage.writeAttachment(mailbox.id(), messageId,
                            attachmentId, parsedAttachment.data());
                    writtenPaths.add(attachmentPath);
                    attachments.add(new StoredAttachment(attachmentId, messageId, mailbox.id(),
                            parsedAttachment.filename(), parsedAttachment.contentType(),
                            parsedAttachment.data().length, attachmentPath, parsedAttachment.inline(),
                            parsedAttachment.contentId()));
                }
                StoredMessage message = new StoredMessage(messageId, mailbox.id(), dedupeKey,
                        parsed.rfcMessageId(), parsed.from() == null ? null : parsed.from().address(),
                        parsed.from() == null ? null : parsed.from().name(),
                        json(parsed.to()), json(parsed.cc()), parsed.subject(), now, raw.length,
                        rawPath, parsed.text(), parsed.html(), !attachments.isEmpty(), now);
                pending.add(new Pending(mailbox, message, attachments, dedupeKey,
                        List.copyOf(writtenPaths.subList(pathStart, writtenPaths.size()))));
            }

            Map<String, String> duplicateIds = new LinkedHashMap<>();
            transactions.executeWithoutResult(status -> {
                List<Pending> locked = pending.stream()
                        .sorted((a, b) -> a.message().mailboxId().compareTo(b.message().mailboxId()))
                        .toList();
                for (Pending item : locked) {
                    var current = repository.lockMailbox(item.mailbox().id());
                    if (current.isEmpty() || !current.get().active()) {
                        throw new InactiveMailbox();
                    }
                }
                for (Pending item : locked) {
                    var raced = repository.findMessageByDedupe(item.mailbox().id(), item.dedupeKey());
                    if (raced.isPresent()) {
                        duplicateIds.put(item.mailbox().id(), raced.get().id());
                        continue;
                    }
                    repository.insertMessage(item.message());
                    for (StoredAttachment attachment : item.attachments()) {
                        repository.insertAttachment(attachment);
                    }
                }
            });
            for (Pending item : pending) {
                String duplicateId = duplicateIds.get(item.mailbox().id());
                if (duplicateId != null) {
                    cleanup(item.paths());
                    results.put(item.mailbox().id(), new Delivery(duplicateId, true));
                } else {
                    results.put(item.mailbox().id(), new Delivery(item.message().id(), false));
                    log.info("Stored inbound message {} for {}", item.message().id(), item.mailbox().address());
                }
            }
            List<Delivery> ordered = new ArrayList<>();
            for (Mailbox mailbox : mailboxes) {
                Delivery delivery = results.get(mailbox.id());
                if (delivery != null) ordered.add(delivery);
            }
            return ordered;
        } catch (InactiveMailbox inactive) {
            cleanup(writtenPaths);
            throw inactive;
        } catch (DataIntegrityViolationException conflict) {
            cleanup(writtenPaths);
            if (isUniqueViolation(conflict)) {
                throw new IllegalStateException("duplicate message raced during inbound storage", conflict);
            }
            throw new IllegalStateException("inbound message violates a database constraint", conflict);
        } catch (IOException ex) {
            cleanup(writtenPaths);
            throw new IllegalStateException("cannot store inbound message", ex);
        } catch (RuntimeException ex) {
            cleanup(writtenPaths);
            throw ex;
        }
    }

    private void cleanup(List<String> paths) {
        for (String path : paths) {
            try {
                storage.delete(path);
            } catch (RuntimeException ex) {
                log.warn("Could not remove partially stored message file {}", path, ex);
            }
        }
    }

    private String json(List<?> values) throws JsonProcessingException {
        return objectMapper.writeValueAsString(values == null ? List.of() : values);
    }

    private static boolean isUniqueViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause instanceof SQLException sql) {
            if ("23505".equals(sql.getSQLState()) || sql.getErrorCode() == 1062) return true;
            String message = sql.getMessage();
            return message != null && message.toLowerCase().contains("unique");
        }
        String message = cause.getMessage();
        return message != null && message.toLowerCase().contains("unique");
    }

    private static String dedupeKey(String rfcMessageId, byte[] raw) {
        String source = rfcMessageId == null || rfcMessageId.isBlank()
                ? "raw:" + sha256(raw)
                : "mid:" + rfcMessageId.trim();
        return sha256(source.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte value : digest) out.append(String.format("%02x", value));
            return out.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Delivery(String messageId, boolean duplicate) {
    }

    public static final class InactiveMailbox extends RuntimeException {
    }

    public static final class AttachmentLimitExceeded extends RuntimeException {
    }

    public static final class MessageTooLargeException extends RuntimeException {
    }

    private record Pending(Mailbox mailbox, StoredMessage message, List<StoredAttachment> attachments,
                           String dedupeKey, List<String> paths) {
    }
}
