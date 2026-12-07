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
import java.util.ArrayList;
import java.util.List;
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
        if (raw.length > properties.getMaxMessageBytes()) {
            throw new IllegalArgumentException("message exceeds configured maximum size");
        }
        MailParser.ParsedMail parsed = parser.parse(raw);
        String dedupeKey = dedupeKey(parsed.rfcMessageId(), raw);
        String messageId = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        List<String> writtenPaths = new ArrayList<>();
        List<StoredAttachment> attachments = new ArrayList<>();
        try {
            String rawPath = storage.writeInboundRaw(mailbox.id(), messageId, raw);
            writtenPaths.add(rawPath);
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

            transactions.executeWithoutResult(status -> {
                var current = repository.lockMailbox(mailbox.id());
                if (current.isEmpty() || !current.get().active()) {
                    throw new InactiveMailbox();
                }
                var raced = repository.findMessageByDedupe(mailbox.id(), dedupeKey);
                if (raced.isPresent()) {
                    throw new DuplicateDelivery(raced.get().id());
                }
                repository.insertMessage(message);
                for (StoredAttachment attachment : attachments) {
                    repository.insertAttachment(attachment);
                }
            });
            log.info("Stored inbound message {} for {}", messageId, mailbox.address());
            return new Delivery(messageId, false);
        } catch (InactiveMailbox inactive) {
            cleanup(writtenPaths);
            throw inactive;
        } catch (DuplicateDelivery duplicate) {
            cleanup(writtenPaths);
            return new Delivery(duplicate.messageId, true);
        } catch (DataIntegrityViolationException duplicate) {
            cleanup(writtenPaths);
            return repository.findMessageByDedupe(mailbox.id(), dedupeKey)
                    .map(m -> new Delivery(m.id(), true))
                    .orElseThrow(() -> new IllegalStateException("duplicate message disappeared", duplicate));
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

    private static final class DuplicateDelivery extends RuntimeException {
        private final String messageId;

        private DuplicateDelivery(String messageId) {
            this.messageId = messageId;
        }
    }
}
