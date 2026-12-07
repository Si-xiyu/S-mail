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
        if (repository.claimSubmission(submission.id(), now) != 1) return;
        guard.begin(submission.mailboxId());
        try {
            var mailbox = repository.findMailbox(submission.mailboxId());
            if (mailbox.isEmpty() || !mailbox.get().active()) {
                failTerminal(submission, "mailbox is no longer active");
                return;
            }
            List<SubmissionRecipient> recipients = recipients(submission);
            byte[] raw = null;
            String firstError = null;
            boolean transientFailure = false;
            for (SubmissionRecipient recipient : recipients) {
                if (!recipient.pending()) continue;
                if (raw == null) raw = storage.read(submission.rawPath());
                try {
                    sender.send(submission, raw, List.of(recipient.address()));
                    repository.updateSubmissionRecipient(submission.id(), recipient.address(),
                            "DELIVERED", null);
                } catch (SmtpSender.DeliveryFailure failure) {
                    if (failure.permanent()) {
                        repository.updateSubmissionRecipient(submission.id(), recipient.address(),
                                "FAILED", cap(failure.getMessage()));
                        firstError = failure.getMessage();
                    } else {
                        firstError = failure.getMessage();
                        transientFailure = true;
                        break;
                    }
                } catch (RuntimeException ex) {
                    firstError = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                    transientFailure = true;
                    break;
                }
            }
            finishRound(submission, recipients, firstError, transientFailure);
        } catch (IOException ex) {
            finishRound(submission, repository.listSubmissionRecipients(submission.id()),
                    ex.getMessage(), true);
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

    private void finishRound(Submission submission, List<SubmissionRecipient> before, String error,
                             boolean transientFailure) {
        int attempts = submission.attempts() + 1;
        long now = System.currentTimeMillis();
        List<SubmissionRecipient> rows = repository.listSubmissionRecipients(submission.id());
        boolean pending = rows.stream().anyMatch(SubmissionRecipient::pending);
        if (pending && attempts >= Math.max(1, properties.getDelivery().getMaxAttempts())) {
            for (SubmissionRecipient row : rows) {
                if (row.pending()) {
                    repository.updateSubmissionRecipient(submission.id(), row.address(), "FAILED",
                            cap(error == null ? "delivery attempts exhausted" : error));
                }
            }
            rows = repository.listSubmissionRecipients(submission.id());
            pending = false;
        }
        String status;
        Long deliveredAt = null;
        long next = now;
        String message = cap(error);
        if (pending) {
            status = "QUEUED";
            next = now + Math.min(300_000L, 15_000L * attempts);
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
                deliveredAt));
        if (updated == 0) {
            log.warn("Ignoring stale delivery result for submission {}", submission.id());
            return;
        }
        log.info("Native submission {} is {} after {} attempt(s){}", submission.id(), status, attempts,
                error == null ? "" : ": " + error);
    }

    private void failTerminal(Submission submission, String error) {
        long now = System.currentTimeMillis();
        for (SubmissionRecipient row : repository.listSubmissionRecipients(submission.id())) {
            if (row.pending()) {
                repository.updateSubmissionRecipient(submission.id(), row.address(), "FAILED", cap(error));
            }
        }
        boolean delivered = repository.listSubmissionRecipients(submission.id()).stream()
                .anyMatch(SubmissionRecipient::delivered);
        repository.updateSubmissionIfDelivering(new Submission(submission.id(), submission.mailboxId(),
                submission.idempotencyKey(), submission.rfcMessageId(), submission.envelopeFrom(),
                submission.recipientsJson(), submission.subject(), submission.rawPath(),
                delivered ? "PARTIAL" : "FAILED",
                submission.attempts() + 1, cap(error), now, submission.createdAt(), now, null));
    }

    private static String cap(String value) {
        if (value == null) return null;
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
