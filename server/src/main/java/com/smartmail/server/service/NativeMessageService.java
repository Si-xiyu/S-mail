package com.smartmail.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.api.ApiException;
import com.smartmail.server.api.MessageDtos;
import com.smartmail.server.domain.MailAddress;
import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.domain.StoredAttachment;
import com.smartmail.server.domain.StoredMessage;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.storage.MessageStorage;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

@Service
public class NativeMessageService {
    private final MailboxService mailboxes;
    private final NativeMailRepository repository;
    private final MessageStorage storage;
    private final ObjectMapper objectMapper;

    public NativeMessageService(MailboxService mailboxes, NativeMailRepository repository,
                                MessageStorage storage, ObjectMapper objectMapper) {
        this.mailboxes = mailboxes;
        this.repository = repository;
        this.storage = storage;
        this.objectMapper = objectMapper;
    }

    public MessageDtos.ListResponse list(String mailboxId, int limit, int offset) {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        int safeLimit = Math.max(1, Math.min(100, limit));
        int safeOffset = Math.max(0, offset);
        List<StoredMessage> rows = repository.listMessages(mailbox.id(), safeLimit, safeOffset);
        List<MessageDtos.Summary> items = rows.stream().map(this::summary).toList();
        return new MessageDtos.ListResponse(items, repository.countMessages(mailbox.id()), safeLimit, safeOffset);
    }

    public MessageDtos.Detail detail(String mailboxId, String messageId) {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        StoredMessage message = requireMessage(mailbox, messageId);
        List<MessageDtos.Address> to = addresses(message.toJson());
        List<MessageDtos.Address> cc = addresses(message.ccJson());
        List<MessageDtos.Attachment> attachments = repository.listAttachments(message.id()).stream()
                .map(MessageDtos.Attachment::from).toList();
        return MessageDtos.Detail.from(message, to, cc, attachments, iso(message.receivedAt()));
    }

    public RawMessage raw(String mailboxId, String messageId) throws IOException {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        StoredMessage message = requireMessage(mailbox, messageId);
        return new RawMessage(storage.open(message.rawPath()), storage.size(message.rawPath()));
    }

    public AttachmentStream attachment(String mailboxId, String messageId, String attachmentId)
            throws IOException {
        Mailbox mailbox = mailboxes.requireActive(mailboxId);
        StoredMessage message = requireMessage(mailbox, messageId);
        StoredAttachment attachment = repository.findAttachment(attachmentId)
                .filter(row -> message.id().equals(row.messageId()) && mailbox.id().equals(row.mailboxId()))
                .orElseThrow(() -> new ApiException(404, "MESSAGE_NOT_FOUND", "attachment not found"));
        return new AttachmentStream(attachment, storage.open(attachment.storagePath()), attachment.sizeBytes());
    }

    private StoredMessage requireMessage(Mailbox mailbox, String messageId) {
        return repository.findMessage(messageId)
                .filter(message -> mailbox.id().equals(message.mailboxId()))
                .orElseThrow(() -> new ApiException(404, "MESSAGE_NOT_FOUND", "message not found"));
    }

    private MessageDtos.Summary summary(StoredMessage message) {
        List<MessageDtos.Address> to = addresses(message.toJson());
        return new MessageDtos.Summary(message.id(),
                new MessageDtos.Address(message.fromAddress(), message.fromName()),
                to, message.subject(), iso(message.receivedAt()), message.sizeBytes(),
                message.hasAttachment(), preview(message));
    }

    private List<MessageDtos.Address> addresses(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<MailAddress> values = objectMapper.readValue(json, new TypeReference<>() {
            });
            return values.stream().map(MessageDtos.Address::from).toList();
        } catch (IOException ex) {
            return List.of();
        }
    }

    private static String preview(StoredMessage message) {
        String text = message.textBody();
        if (text == null || text.isBlank()) text = message.htmlBody();
        if (text == null) return "";
        String value = text.replaceAll("(?is)<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return value.length() <= 200 ? value : value.substring(0, 200);
    }

    private static String iso(long epochMillis) {
        return Instant.ofEpochMilli(epochMillis).toString();
    }

    public record RawMessage(InputStream stream, long size) {
    }

    public record AttachmentStream(StoredAttachment attachment, InputStream stream, long sizeBytes) {
        public String filename() { return attachment.filename() == null ? "attachment" : attachment.filename(); }
        public String contentType() { return attachment.contentType(); }
    }
}
