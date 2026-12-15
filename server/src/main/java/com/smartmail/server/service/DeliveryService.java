package com.smartmail.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Submission;
import com.smartmail.server.domain.SubmissionRecipient;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.storage.MessageStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Service
public class DeliveryService {
    private static final Logger log = LoggerFactory.getLogger(DeliveryService.class);

    private final NativeMailRepository repository;
    private final MessageStorage storage;
    private final SmtpSender sender;
    private final ObjectMapper objectMapper;
    private final NativeServerProperties properties;
    private final DeliveryGuard guard;

    public DeliveryService(NativeMailRepository repository, MessageStorage storage, SmtpSender sender,
                           ObjectMapper objectMapper, NativeServerProperties properties, DeliveryGuard guard) {
        this.repository = repository;
        this.storage = storage;
        this.sender = sender;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.guard = guard;
    }

    public void deliver(Submission due) {
        Submission submission = repository.findSubmission(due.id()).orElse(null);
        if (submission == null || !"QUEUED".equals(submission.status())) return;
        long now = System.currentTimeMillis();
        String leaseToken = UUID.randomUUID().toString();
        if (repository.claimSubmission(submission.id(), leaseToken, now) != 1) return;
        guard.begin(submission.mailboxId());
        try {
            var mailbox = repository.findMailbox(submission.mailboxId());
            if (mailbox.isEmpty() || !mailbox.get().active()) {
                failTerminal(submission, leaseToken, "mailbox is no longer active");
                return;
            }
            List<SubmissionRecipient> recipients = recipients(submission);
            byte[] raw = null;
            String firstError = null;
            for (SubmissionRecipient recipient : recipients) {
                if (!recipient.pending()) continue;
                if (raw == null) raw = storage.read(submission.rawPath());
                int attempts = recipient.attempts() + 1;
                try {
                    sender.send(submission, raw, List.of(recipient.address()));
                    repository.updateSubmissionRecipient(submission.id(), recipient.address(),
                            "DELIVERED", attempts, null, leaseToken);
                } catch (SmtpSender.DeliveryFailure failure) {
                    firstError = failure.getMessage();
                    repository.updateSubmissionRecipient(submission.id(), recipient.address(),
                            failure.permanent() ? "FAILED" : "PENDING", attempts,
                            cap(failure.getMessage()), leaseToken);
                } catch (RuntimeException ex) {
                    firstError = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                    repository.updateSubmissionRecipient(submission.id(), recipient.address(),
                            "PENDING", attempts, cap(firstError), leaseToken);
                }
            }
            finishRound(submission, leaseToken, firstError);
        } catch (IOException ex) {
            incrementPendingAttempts(submission, ex.getMessage(), leaseToken);
            finishRound(submission, leaseToken, ex.getMessage());
        } finally {
            guard.end(submission.mailboxId());
        }
    }

    private List<SubmissionRecipient> recipients(Submission submission) throws IOException {
        List<SubmissionRecipient> rows = repository.listSubmissionRecipients(submission.id());
        if (!rows.isEmpty()) return rows;
        // Backward compatibility for rows created before recipient tracking existed.
        List<String> all = objectMapper.readValue(submission.recipientsJson(), new TypeReference<>() {
        });
        repository.insertSubmissionRecipients(submission.id(), all);
        return repository.listSubmissionRecipients(submission.id());
    }

    private void finishRound(Submission submission, String leaseToken, String error) {
        int attempts = submission.attempts() + 1;
        long now = System.currentTimeMillis();
        List<SubmissionRecipient> rows = repository.listSubmissionRecipients(submission.id());
        int maxAttempts = Math.max(1, properties.getDelivery().getMaxAttempts());
        for (SubmissionRecipient row : rows) {
            if (row.pending() && row.attempts() >= maxAttempts) {
                repository.updateSubmissionRecipient(submission.id(), row.address(), "FAILED",
                        row.attempts(), cap(error == null ? "delivery attempts exhausted" : error), leaseToken);
            }
        }
        rows = repository.listSubmissionRecipients(submission.id());
        boolean pending = rows.stream().anyMatch(SubmissionRecipient::pending);
        String status;
        Long deliveredAt = null;
        long next = now;
        String message = cap(error);
        if (pending) {
            status = "QUEUED";
            next = now + Math.min(300_000L, Math.max(100L, properties.getDelivery().getRetryDelayMs()) * attempts);
        } else {
            boolean delivered = rows.stream().anyMatch(SubmissionRecipient::delivered);
            boolean failed = rows.stream().anyMatch(SubmissionRecipient::failed);
            if (delivered && failed) status = "PARTIAL";
            else if (delivered) {
                status = "DELIVERED";
                deliveredAt = now;
                message = null;
            } else status = "FAILED";
        }
        int updated = repository.updateSubmissionIfDelivering(new Submission(submission.id(),
                submission.mailboxId(), submission.idempotencyKey(), submission.rfcMessageId(),
                submission.envelopeFrom(), submission.recipientsJson(), submission.subject(),
                submission.rawPath(), status, attempts, message, next, submission.createdAt(), now,
                deliveredAt), leaseToken);
        if (updated == 0) {
            log.warn("Ignoring stale delivery result for submission {}", submission.id());
            return;
        }
        if (!"QUEUED".equals(status)) {
            cleanupRaw(submission);
        }
        log.info("Native submission {} is {} after {} attempt(s){}", submission.id(), status, attempts,
                error == null ? "" : ": " + error);
    }

    private void incrementPendingAttempts(Submission submission, String error, String leaseToken) {
        for (SubmissionRecipient row : repository.listSubmissionRecipients(submission.id())) {
            if (row.pending()) {
                repository.updateSubmissionRecipient(submission.id(), row.address(), "PENDING",
                        row.attempts() + 1, cap(error), leaseToken);
            }
        }
    }

    private void failTerminal(Submission submission, String leaseToken, String error) {
        long now = System.currentTimeMillis();
        for (SubmissionRecipient row : repository.listSubmissionRecipients(submission.id())) {
            if (row.pending()) {
                repository.updateSubmissionRecipient(submission.id(), row.address(), "FAILED",
                        row.attempts() + 1, cap(error), leaseToken);
            }
        }
        boolean delivered = repository.listSubmissionRecipients(submission.id()).stream()
                .anyMatch(SubmissionRecipient::delivered);
        int updated = repository.updateSubmissionIfDelivering(new Submission(submission.id(),
                submission.mailboxId(), submission.idempotencyKey(), submission.rfcMessageId(),
                submission.envelopeFrom(), submission.recipientsJson(), submission.subject(),
                submission.rawPath(), delivered ? "PARTIAL" : "FAILED",
                submission.attempts() + 1, cap(error), now, submission.createdAt(), now, null), leaseToken);
        if (updated > 0) {
            cleanupRaw(submission);
        }
    }

    /** Removes raw files whose status was already terminal when the process crashed. */
    public void cleanupTerminalRawFiles() {
        for (int round = 0; round < 100; round++) {
            List<Submission> rows = repository.terminalSubmissionsWithRaw(1000);
            if (rows.isEmpty()) return;
            boolean progress = false;
            for (Submission submission : rows) {
                if (!storage.exists(submission.rawPath())) {
                    repository.clearRawPath(submission.id());
                    progress = true;
                } else if (cleanupRaw(submission)) {
                    progress = true;
                }
            }
            if (!progress || rows.size() < 1000) return;
        }
    }

    private boolean cleanupRaw(Submission submission) {
        try {
            storage.delete(submission.rawPath());
            repository.clearRawPath(submission.id());
            return true;
        } catch (RuntimeException ex) {
            log.warn("Could not remove terminal outbound raw file for {}", submission.id(), ex);
            return false;
        }
    }

    private static String cap(String value) {
        if (value == null) return null;
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
