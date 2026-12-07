package com.smartmail.server.repository;

import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.domain.StoredAttachment;
import com.smartmail.server.domain.StoredMessage;
import com.smartmail.server.domain.Submission;
import com.smartmail.server.domain.SubmissionRecipient;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

@Repository
public class NativeMailRepository {
    private static final RowMapper<Mailbox> MAILBOX = (rs, i) -> new Mailbox(
            rs.getString("id"),
            rs.getString("address"),
            rs.getString("local_part"),
            rs.getString("display_name"),
            rs.getString("status"),
            rs.getInt("generation"),
            rs.getLong("created_at"),
            nullableLong(rs, "deleted_at"));

    private static final RowMapper<StoredMessage> MESSAGE = (rs, i) -> new StoredMessage(
            rs.getString("id"),
            rs.getString("mailbox_id"),
            rs.getString("dedupe_key"),
            rs.getString("rfc_message_id"),
            rs.getString("from_address"),
            rs.getString("from_name"),
            rs.getString("to_json"),
            rs.getString("cc_json"),
            rs.getString("subject"),
            rs.getLong("received_at"),
            rs.getLong("size_bytes"),
            rs.getString("raw_path"),
            rs.getString("text_body"),
            rs.getString("html_body"),
            rs.getBoolean("has_attachment"),
            rs.getLong("created_at"));

    private static final RowMapper<StoredAttachment> ATTACHMENT = (rs, i) -> new StoredAttachment(
            rs.getString("id"),
            rs.getString("message_id"),
            rs.getString("mailbox_id"),
            rs.getString("filename"),
            rs.getString("content_type"),
            rs.getLong("size_bytes"),
            rs.getString("storage_path"),
            rs.getBoolean("inline_flag"),
            rs.getString("content_id"));

    private static final RowMapper<Submission> SUBMISSION = (rs, i) -> new Submission(
            rs.getString("id"),
            rs.getString("mailbox_id"),
            rs.getString("idempotency_key"),
            rs.getString("rfc_message_id"),
            rs.getString("envelope_from"),
            rs.getString("recipients_json"),
            rs.getString("subject"),
            rs.getString("raw_path"),
            rs.getString("status"),
            rs.getInt("attempts"),
            rs.getString("last_error"),
            rs.getLong("next_attempt_at"),
            rs.getLong("created_at"),
            rs.getLong("updated_at"),
            nullableLong(rs, "delivered_at"));

    private static final RowMapper<SubmissionRecipient> SUBMISSION_RECIPIENT = (rs, i) ->
            new SubmissionRecipient(rs.getString("submission_id"), rs.getString("address"),
                    rs.getString("status"), rs.getInt("attempts"), rs.getString("last_error"));

    private final JdbcTemplate jdbc;

    public NativeMailRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- mailbox lifecycle ----

    public Optional<Mailbox> findMailbox(String id) {
        return optional("SELECT * FROM native_mailbox WHERE id = ?", MAILBOX, id);
    }

    /**
     * Locks the mailbox row for the duration of the caller's transaction. Inbound delivery and
     * permanent deletion both use it so a message cannot be stored after the mailbox is gone.
     */
    public Optional<Mailbox> lockMailbox(String id) {
        return optional("SELECT * FROM native_mailbox WHERE id = ? FOR UPDATE", MAILBOX, id);
    }

    public Optional<Mailbox> findActiveByAddress(String address) {
        return optional("""
                SELECT m.* FROM native_mailbox m
                JOIN native_mailbox_claim c ON c.mailbox_id = m.id
                WHERE c.address = ? AND m.status = 'ACTIVE'
                """, MAILBOX, address);
    }

    public Optional<String> findClaimMailboxId(String address) {
        return optional("SELECT mailbox_id FROM native_mailbox_claim WHERE address = ?",
                (rs, i) -> rs.getString(1), address);
    }

    public int maxGeneration(String address) {
        Integer value = jdbc.queryForObject(
                "SELECT COALESCE(MAX(generation), 0) FROM native_mailbox WHERE address = ?",
                Integer.class, address);
        return value == null ? 0 : value;
    }

    public void insertMailbox(Mailbox mailbox) {
        jdbc.update("""
                INSERT INTO native_mailbox
                    (id, address, local_part, display_name, status, generation, created_at, deleted_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, mailbox.id(), mailbox.address(), mailbox.localPart(), mailbox.displayName(),
                mailbox.status(), mailbox.generation(), mailbox.createdAt(), mailbox.deletedAt());
    }

    public void insertClaim(String address, String mailboxId, int generation, long createdAt) {
        jdbc.update("""
                INSERT INTO native_mailbox_claim (address, mailbox_id, generation, created_at)
                VALUES (?, ?, ?, ?)
                """, address, mailboxId, generation, createdAt);
    }

    public int deleteClaim(String address, String mailboxId) {
        return jdbc.update("DELETE FROM native_mailbox_claim WHERE address = ? AND mailbox_id = ?",
                address, mailboxId);
    }

    public int markDeleting(String mailboxId) {
        return jdbc.update("UPDATE native_mailbox SET status = 'DELETING' WHERE id = ? AND status = 'ACTIVE'",
                mailboxId);
    }

    public void markDeleted(String mailboxId, long deletedAt) {
        jdbc.update("UPDATE native_mailbox SET status = 'DELETED', deleted_at = ? WHERE id = ?",
                deletedAt, mailboxId);
    }

    public List<Mailbox> findDeleting() {
        return jdbc.query("SELECT * FROM native_mailbox WHERE status = 'DELETING'", MAILBOX);
    }

    public List<String> activeMailboxIds() {
        return jdbc.queryForList("SELECT id FROM native_mailbox WHERE status IN ('ACTIVE', 'DELETING')",
                String.class);
    }

    public List<String> knownMailboxIds() {
        return jdbc.queryForList("SELECT id FROM native_mailbox", String.class);
    }

    // ---- inbound messages ----

    public Optional<StoredMessage> findMessage(String id) {
        return optional("SELECT * FROM native_message WHERE id = ?", MESSAGE, id);
    }

    public Optional<StoredMessage> findMessageByDedupe(String mailboxId, String dedupeKey) {
        return optional("SELECT * FROM native_message WHERE mailbox_id = ? AND dedupe_key = ?",
                MESSAGE, mailboxId, dedupeKey);
    }

    public void insertMessage(StoredMessage message) {
        jdbc.update("""
                INSERT INTO native_message
                    (id, mailbox_id, dedupe_key, rfc_message_id, from_address, from_name,
                     to_json, cc_json, subject, received_at, size_bytes, raw_path, text_body,
                     html_body, has_attachment, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, message.id(), message.mailboxId(), message.dedupeKey(), message.rfcMessageId(),
                message.fromAddress(), message.fromName(), message.toJson(), message.ccJson(),
                message.subject(), message.receivedAt(), message.sizeBytes(), message.rawPath(),
                message.textBody(), message.htmlBody(), message.hasAttachment(), message.createdAt());
    }

    public List<StoredMessage> listMessages(String mailboxId, int limit, int offset) {
        return jdbc.query("""
                SELECT * FROM native_message WHERE mailbox_id = ?
                ORDER BY received_at DESC, id DESC LIMIT ? OFFSET ?
                """, MESSAGE, mailboxId, limit, offset);
    }

    public long countMessages(String mailboxId) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM native_message WHERE mailbox_id = ?",
                Long.class, mailboxId);
        return value == null ? 0 : value;
    }

    public void insertAttachment(StoredAttachment attachment) {
        jdbc.update("""
                INSERT INTO native_attachment
                    (id, message_id, mailbox_id, filename, content_type, size_bytes,
                     storage_path, inline_flag, content_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, attachment.id(), attachment.messageId(), attachment.mailboxId(), attachment.filename(),
                attachment.contentType(), attachment.sizeBytes(), attachment.storagePath(),
                attachment.inline(), attachment.contentId());
    }

    public List<StoredAttachment> listAttachments(String messageId) {
        return jdbc.query("SELECT * FROM native_attachment WHERE message_id = ? ORDER BY filename",
                ATTACHMENT, messageId);
    }

    public Optional<StoredAttachment> findAttachment(String id) {
        return optional("SELECT * FROM native_attachment WHERE id = ?", ATTACHMENT, id);
    }

    public void deleteMailboxData(String mailboxId) {
        jdbc.update("DELETE FROM native_attachment WHERE mailbox_id = ?", mailboxId);
        jdbc.update("DELETE FROM native_message WHERE mailbox_id = ?", mailboxId);
        jdbc.update("DELETE FROM native_submission_recipient WHERE submission_id IN "
                + "(SELECT id FROM native_submission WHERE mailbox_id = ?)", mailboxId);
        jdbc.update("DELETE FROM native_submission WHERE mailbox_id = ?", mailboxId);
    }

    // ---- outbound submissions ----

    public void insertSubmission(Submission submission) {
        jdbc.update("""
                INSERT INTO native_submission
                    (id, mailbox_id, idempotency_key, rfc_message_id, envelope_from, recipients_json,
                     subject, raw_path, status, attempts, last_error, next_attempt_at, created_at,
                     updated_at, delivered_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, submission.id(), submission.mailboxId(), submission.idempotencyKey(),
                submission.rfcMessageId(), submission.envelopeFrom(), submission.recipientsJson(),
                submission.subject(), submission.rawPath(), submission.status(), submission.attempts(),
                submission.lastError(), submission.nextAttemptAt(), submission.createdAt(),
                submission.updatedAt(), submission.deliveredAt());
    }

    public void insertSubmissionRecipients(String submissionId, List<String> addresses) {
        for (String address : addresses) {
            jdbc.update("INSERT INTO native_submission_recipient "
                    + "(submission_id, address, status, attempts, last_error) "
                    + "VALUES (?, ?, 'PENDING', 0, NULL)", submissionId, address);
        }
    }

    public List<SubmissionRecipient> listSubmissionRecipients(String submissionId) {
        return jdbc.query("SELECT * FROM native_submission_recipient WHERE submission_id = ? ORDER BY address",
                SUBMISSION_RECIPIENT, submissionId);
    }

    public int updateSubmissionRecipient(String submissionId, String address, String status, int attempts,
                                         String lastError, String leaseToken) {
        return jdbc.update("""
                UPDATE native_submission_recipient
                SET status = ?, attempts = ?, last_error = ?
                WHERE submission_id = ? AND address = ?
                  AND EXISTS (SELECT 1 FROM native_submission s
                              WHERE s.id = ? AND s.status = 'DELIVERING' AND s.lease_token = ?)
                """, status, attempts, lastError, submissionId, address, submissionId, leaseToken);
    }

    public Optional<Submission> findSubmission(String id) {
        return optional("SELECT * FROM native_submission WHERE id = ?", SUBMISSION, id);
    }

    public Optional<Submission> findSubmissionByKey(String mailboxId, String idempotencyKey) {
        return optional("""
                SELECT * FROM native_submission
                WHERE mailbox_id = ? AND idempotency_key = ?
                ORDER BY created_at LIMIT 1
                """, SUBMISSION, mailboxId, idempotencyKey);
    }

    public List<Submission> listDue(long now, int limit) {
        return jdbc.query("""
                SELECT * FROM native_submission
                WHERE status = 'QUEUED' AND next_attempt_at <= ?
                ORDER BY next_attempt_at, created_at LIMIT ?
                """, SUBMISSION, now, limit);
    }

    public List<Submission> terminalSubmissionsWithRaw(int limit) {
        return jdbc.query("""
                SELECT * FROM native_submission
                WHERE status IN ('DELIVERED', 'PARTIAL', 'FAILED') AND raw_path <> ''
                ORDER BY created_at LIMIT ?
                """, SUBMISSION, limit);
    }

    public void clearRawPath(String submissionId) {
        jdbc.update("UPDATE native_submission SET raw_path = '' WHERE id = ?", submissionId);
    }

    public List<Submission> listSubmissions(String mailboxId, int limit, int offset) {
        return jdbc.query("""
                SELECT * FROM native_submission WHERE mailbox_id = ?
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, SUBMISSION, mailboxId, limit, offset);
    }

    /**
     * Atomically claims a queued submission so a second worker cannot send the same message.
     * Returns 1 when this caller won the claim, 0 when another worker already took it.
     */
    public int claimSubmission(String id, String leaseToken, long updatedAt) {
        return jdbc.update("UPDATE native_submission SET status = 'DELIVERING', lease_token = ?, updated_at = ? "
                + "WHERE id = ? AND status = 'QUEUED'", leaseToken, updatedAt, id);
    }

    public int updateSubmissionIfDelivering(Submission submission, String leaseToken) {
        return jdbc.update("""
                UPDATE native_submission
                SET status = ?, attempts = ?, last_error = ?, next_attempt_at = ?,
                    updated_at = ?, delivered_at = ?
                WHERE id = ? AND status = 'DELIVERING' AND lease_token = ?
                """, submission.status(), submission.attempts(), submission.lastError(),
                submission.nextAttemptAt(), submission.updatedAt(), submission.deliveredAt(),
                submission.id(), leaseToken);
    }

    public void requeueDelivering() {
        jdbc.update("UPDATE native_submission SET status = 'QUEUED', lease_token = NULL, next_attempt_at = ? WHERE status = 'DELIVERING'",
                System.currentTimeMillis());
    }

    public int requeueStaleDelivering(long cutoff, long now) {
        return jdbc.update("UPDATE native_submission SET status = 'QUEUED', lease_token = NULL, next_attempt_at = ? "
                + "WHERE status = 'DELIVERING' AND updated_at < ?", now, cutoff);
    }

    private <T> Optional<T> optional(String sql, RowMapper<T> mapper, Object... args) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(sql, mapper, args));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
