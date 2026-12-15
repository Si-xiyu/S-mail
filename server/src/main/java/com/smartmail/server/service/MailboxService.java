package com.smartmail.server.service;

import com.smartmail.server.api.ApiException;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.storage.MessageStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class MailboxService {
    private static final Logger log = LoggerFactory.getLogger(MailboxService.class);
    private static final Set<String> RESERVED = Set.of(
            "postmaster", "abuse", "admin", "root", "mailer-daemon", "no-reply", "noreply");

    private final NativeMailRepository repository;
    private final NativeServerProperties properties;
    private final MessageStorage storage;
    private final TransactionTemplate transactions;
    private final DeliveryGuard deliveryGuard;

    public MailboxService(NativeMailRepository repository, NativeServerProperties properties,
                          MessageStorage storage, TransactionTemplate transactions, DeliveryGuard deliveryGuard) {
        this.repository = repository;
        this.properties = properties;
        this.storage = storage;
        this.transactions = transactions;
        this.deliveryGuard = deliveryGuard;
    }

    public String domain() {
        return properties.getDomain().trim().toLowerCase(Locale.ROOT);
    }

    public Mailbox create(String localPart, String displayName) {
        String local = normalizeLocalPart(localPart);
        String address = local + "@" + domain();
        if (address.length() > 254) {
            throw new ApiException(400, "INVALID_LOCAL_PART", "address exceeds 254 characters");
        }
        try {
            Mailbox created = transactions.execute(status -> {
                var claim = repository.findClaimMailboxId(address);
                if (claim.isPresent()) {
                    var owner = repository.findMailbox(claim.get());
                    // Heal an orphaned claim left by a crash; never steal a live/deleting mailbox.
                    if (owner.isPresent() && !owner.get().deleted()) {
                        throw new ApiException(409, "ADDRESS_IN_USE", "address already has an active mailbox");
                    }
                    repository.deleteClaim(address, claim.get());
                }
                int generation = repository.maxGeneration(address) + 1;
                long now = System.currentTimeMillis();
                Mailbox mailbox = new Mailbox(UUID.randomUUID().toString(), address, local,
                        normalizeDisplayName(displayName), "ACTIVE", generation, now, null);
                repository.insertMailbox(mailbox);
                repository.insertClaim(address, mailbox.id(), generation, now);
                return mailbox;
            });
            if (created == null) throw new ApiException(500, "INTERNAL_ERROR", "mailbox creation failed");
            return created;
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(409, "ADDRESS_IN_USE", "address already has an active mailbox");
        }
    }

    public Mailbox byAddress(String address) {
        String normalized = normalizeAddress(address);
        return repository.findActiveByAddress(normalized)
                .orElseThrow(() -> new ApiException(404, "MAILBOX_NOT_FOUND", "mailbox not found"));
    }

    public Mailbox requireActive(String id) {
        Mailbox mailbox = requireKnown(id);
        if (mailbox.deleted()) {
            throw deleted(mailbox);
        }
        if (mailbox.deleting()) {
            throw new ApiException(409, "MAILBOX_DELETING", "deletion in progress, retry",
                    Map.of("mailboxId", mailbox.id()));
        }
        if (!mailbox.active()) {
            throw new ApiException(409, "MAILBOX_NOT_ACTIVE", "mailbox is not active");
        }
        return mailbox;
    }

    public Mailbox requireKnown(String id) {
        return repository.findMailbox(requireUuid(id))
                .orElseThrow(() -> new ApiException(404, "MAILBOX_NOT_FOUND", "mailbox not found"));
    }

    public DeleteResult delete(String id, String confirmAddress) {
        Mailbox mailbox = requireKnown(id);
        String expected = mailbox.address().trim().toLowerCase(Locale.ROOT);
        String confirm = confirmAddress == null ? "" : confirmAddress.trim().toLowerCase(Locale.ROOT);
        if (confirm.isEmpty()) {
            throw new ApiException(400, "VALIDATION_ERROR", "confirmAddress is required",
                    Map.of("mailboxId", mailbox.id()));
        }
        if (!expected.equals(confirm)) {
            throw new ApiException(400, "ADDRESS_MISMATCH",
                    "confirmation address does not match the mailbox address",
                    Map.of("mailboxId", mailbox.id()));
        }
        boolean already = mailbox.deleted();
        if (already) {
            return new DeleteResult(mailbox, true);
        }
        AtomicBoolean alreadyByAnotherRequest = new AtomicBoolean(false);
        transactions.executeWithoutResult(status -> {
            var current = repository.lockMailbox(mailbox.id());
            if (current.isEmpty() || current.get().deleted()) {
                alreadyByAnotherRequest.set(true);
                return;
            }
            if (current.get().active()) {
                int changed = repository.markDeleting(mailbox.id());
                if (changed == 0) alreadyByAnotherRequest.set(true);
            } else {
                alreadyByAnotherRequest.set(true);
            }
            // Remove only this mailbox's claim. This also heals a crash between markDeleting and
            // claim removal, and never touches a newer mailbox that reused the same address.
            repository.deleteClaim(current.get().address(), mailbox.id());
        });
        if (!deliveryGuard.awaitIdle(mailbox.id(), 5000)) {
            throw new ApiException(503, "DELETE_RETRY_REQUIRED",
                    "an outbound delivery is still in progress, retry with the same mailbox id",
                    Map.of("mailboxId", mailbox.id()));
        }
        try {
            purge(mailbox.id());
        } catch (RuntimeException ex) {
            log.warn("Deletion of native mailbox {} is incomplete; retry with the same id", mailbox.id(), ex);
            throw new ApiException(503, "DELETE_RETRY_REQUIRED",
                    "mailbox deletion is incomplete, retry with the same mailbox id",
                    Map.of("mailboxId", mailbox.id()));
        }
        Mailbox deleted = requireKnown(mailbox.id());
        return new DeleteResult(deleted, alreadyByAnotherRequest.get());
    }

    private void purge(String mailboxId) {
        repository.deleteMailboxData(mailboxId);
        try {
            storage.deleteMailbox(mailboxId);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot remove native mailbox storage", ex);
        }
        repository.markDeleted(mailboxId, System.currentTimeMillis());
    }

    public void recoverAfterRestart() {
        repository.requeueDelivering();
        for (Mailbox mailbox : repository.findDeleting()) {
            try {
                repository.deleteClaim(mailbox.address(), mailbox.id());
                purge(mailbox.id());
                log.info("Completed interrupted deletion of native mailbox {}", mailbox.id());
            } catch (RuntimeException ex) {
                log.error("Could not finish interrupted deletion of native mailbox {}", mailbox.id(), ex);
            }
        }
        if (!properties.isCleanupOrphans()) {
            log.info("Skipping orphan storage sweep; set SMARTMAIL_NATIVE_CLEANUP_ORPHANS=true after verifying the database");
            return;
        }
        try {
            storage.purgeOrphans(Set.copyOf(repository.activeMailboxIds()));
        } catch (IOException ex) {
            log.error("Could not sweep orphaned native mailbox storage", ex);
        }
    }

    public String normalizeAddress(String address) {
        if (address == null) {
            throw new ApiException(400, "VALIDATION_ERROR", "address is required");
        }
        String normalized = address.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > 254 || !normalized.endsWith("@" + domain())) {
            throw new ApiException(400, "VALIDATION_ERROR", "address does not belong to this server");
        }
        int at = normalized.lastIndexOf('@');
        if (at <= 0) {
            throw new ApiException(400, "VALIDATION_ERROR", "address is invalid");
        }
        normalizeLocalPart(normalized.substring(0, at));
        return normalized;
    }

    public String normalizeLocalPart(String localPart) {
        if (localPart == null) {
            throw new ApiException(400, "INVALID_LOCAL_PART", "localPart is required");
        }
        String local = localPart.trim().toLowerCase(Locale.ROOT);
        if (local.length() < 1 || local.length() > 64) {
            throw new ApiException(400, "INVALID_LOCAL_PART", "localPart must be 1-64 characters");
        }
        if (!local.matches("[a-z0-9](?:[a-z0-9._-]*[a-z0-9])?")) {
            throw new ApiException(400, "INVALID_LOCAL_PART",
                    "localPart must start and end with a letter or digit and may contain . _ -");
        }
        if (local.contains("..")) {
            throw new ApiException(400, "INVALID_LOCAL_PART", "localPart must not contain consecutive dots");
        }
        if (RESERVED.contains(local)) {
            throw new ApiException(400, "INVALID_LOCAL_PART", "localPart is reserved");
        }
        return local;
    }

    private String normalizeDisplayName(String displayName) {
        if (displayName == null) return null;
        String value = displayName.replaceAll("[\\r\\n]", " ").trim();
        return value.isEmpty() ? null : value.substring(0, Math.min(value.length(), 128));
    }

    private ApiException deleted(Mailbox mailbox) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("mailboxId", mailbox.id());
        details.put("address", mailbox.address());
        if (mailbox.deletedAt() != null) details.put("deletedAt", java.time.Instant.ofEpochMilli(mailbox.deletedAt()).toString());
        return new ApiException(410, "MAILBOX_DELETED", "mailbox has been permanently deleted", details);
    }

    private String requireUuid(String id) {
        if (id == null) {
            throw new ApiException(404, "MAILBOX_NOT_FOUND", "mailbox not found");
        }
        try {
            UUID.fromString(id);
            return id;
        } catch (IllegalArgumentException ex) {
            throw new ApiException(404, "MAILBOX_NOT_FOUND", "mailbox not found");
        }
    }

    public record DeleteResult(Mailbox mailbox, boolean alreadyDeleted) {
    }
}
