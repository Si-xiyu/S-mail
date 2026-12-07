package com.smartmail.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Submission;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.storage.MessageStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;

@Service
public class DeliveryService {
    private static final Logger log = LoggerFactory.getLogger(DeliveryService.class);

    private final NativeMailRepository repository;
    private final MessageStorage storage;
    private final SmtpSender sender;
    private final ObjectMapper objectMapper;
    private final NativeServerProperties properties;

    public DeliveryService(NativeMailRepository repository, MessageStorage storage, SmtpSender sender,
                           ObjectMapper objectMapper, NativeServerProperties properties) {
        this.repository = repository;
        this.storage = storage;
        this.sender = sender;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public void deliver(Submission due) {
        Submission submission = repository.findSubmission(due.id()).orElse(null);
        if (submission == null || !"QUEUED".equals(submission.status())) return;
        long now = System.currentTimeMillis();
        repository.updateSubmission(new Submission(submission.id(), submission.mailboxId(),
                submission.idempotencyKey(), submission.rfcMessageId(), submission.envelopeFrom(),
                submission.recipientsJson(), submission.subject(), submission.rawPath(), "DELIVERING",
                submission.attempts(), submission.lastError(), submission.nextAttemptAt(),
                submission.createdAt(), now, submission.deliveredAt()));
        try {
            List<String> recipients = objectMapper.readValue(submission.recipientsJson(), new TypeReference<>() {
            });
            byte[] raw = storage.read(submission.rawPath());
            sender.send(submission, raw, recipients);
            long deliveredAt = System.currentTimeMillis();
            repository.updateSubmission(new Submission(submission.id(), submission.mailboxId(),
                    submission.idempotencyKey(), submission.rfcMessageId(), submission.envelopeFrom(),
                    submission.recipientsJson(), submission.subject(), submission.rawPath(), "DELIVERED",
                    submission.attempts() + 1, null, deliveredAt, submission.createdAt(),
                    deliveredAt, deliveredAt));
            log.info("Delivered native submission {} for {}", submission.id(), submission.envelopeFrom());
        } catch (SmtpSender.DeliveryFailure failure) {
            failOrRetry(submission, failure.getMessage(), failure.permanent());
        } catch (IOException | RuntimeException ex) {
            failOrRetry(submission, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                    false);
        }
    }

    private void failOrRetry(Submission submission, String error, boolean permanent) {
        int attempts = submission.attempts() + 1;
        boolean failed = permanent || attempts >= Math.max(1, properties.getDelivery().getMaxAttempts());
        long now = System.currentTimeMillis();
        long next = failed ? now : now + Math.min(300_000L, 15_000L * attempts);
        String status = failed ? "FAILED" : "QUEUED";
        String message = error == null ? "delivery failed" : error.length() <= 2000 ? error : error.substring(0, 2000);
        repository.updateSubmission(new Submission(submission.id(), submission.mailboxId(),
                submission.idempotencyKey(), submission.rfcMessageId(), submission.envelopeFrom(),
                submission.recipientsJson(), submission.subject(), submission.rawPath(), status,
                attempts, message, next, submission.createdAt(), now, submission.deliveredAt()));
        log.warn("Native submission {} {} after {} attempt(s): {}", submission.id(), status, attempts, message);
    }
}
