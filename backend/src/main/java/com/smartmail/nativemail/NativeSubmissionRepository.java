package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * 原生邮箱发信意图。意图在 HTTP 提交前用独立事务落库，保证网络超时后可用同一
 * Idempotency-Key 安全重试；提交结果与工作台本地邮件通过 server_submission_id 绑定。
 */
@Repository
public class NativeSubmissionRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate requiresNew;

    NativeSubmissionRepository(JdbcTemplate jdbc, ObjectMapper json, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.requiresNew = new TransactionTemplate(transactions);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public String createIntent(long mailboxId, String payloadHash, String subject) {
        String key = UUID.randomUUID().toString();
        // 显式写本地 ISO 时间，避免 SQLite 默认 UTC 与 findReusable 的本地 cutoff 混用。
        LocalDateTime now = LocalDateTime.now();
        requiresNew.executeWithoutResult(status -> jdbc.update(
                "INSERT INTO native_submission(mailbox_id, idempotency_key, payload_hash, subject, status, " +
                        "submitted_at, updated_at) VALUES(?, ?, ?, ?, 'QUEUED', ?, ?)",
                mailboxId, key, payloadHash, cap(subject, 255), now, now));
        return key;
    }

    /**
     * 超时或进程中断后，同一邮箱、同一内容在 30 分钟内复用原 Idempotency-Key，避免重复提交。
     * 已绑定本地邮件的记录不复用：绑定完成后的独立发送即使内容相同也必须创建新意图，
     * 不能被误判为上一次请求的恢复。
     *
     * <p>未绑定意图里只有 FAILED/CANCELLED 允许新建意图。其余状态一律复用同一
     * Idempotency-Key：DELIVERED 等终态说明 Server 可能已经投递，本地落地失败后若新建意图
     * 会重复投递，必须由 Server 按同一幂等键去重；FAILED/CANCELLED 才表示远端正处理结束，
     * 可以安全地重新创建意图。</p>
     */
    public Optional<Row> findReusable(long mailboxId, String payloadHash) {
        if (payloadHash == null) return Optional.empty();
        var cutoff = LocalDateTime.now().minusMinutes(30);
        return jdbc.query("SELECT * FROM native_submission WHERE mailbox_id=? AND payload_hash=? " +
                        "AND mail_id IS NULL AND status NOT IN ('FAILED','CANCELLED') " +
                        "ORDER BY id DESC LIMIT 10",
                (rs, row) -> map(rs), mailboxId, payloadHash).stream()
                .filter(row -> row.submittedAt() == null || row.submittedAt().isAfter(cutoff))
                .findFirst();
    }

    public void markSubmitted(long mailboxId, String key, NativeServerClient.Submission submission) {
        String recipients = write(submission.recipients());
        String results = write(submission.recipientResults());
        LocalDateTime now = LocalDateTime.now();
        requiresNew.executeWithoutResult(status -> jdbc.update(
                "UPDATE native_submission SET server_submission_id=?, rfc_message_id=?, status=?, recipients=?, " +
                        "recipient_results=?, last_error=?, updated_at=? " +
                        "WHERE mailbox_id=? AND idempotency_key=?",
                submission.submissionId(), submission.rfcMessageId(), submission.status(), recipients, results,
                submission.lastError(), now, mailboxId, key));
    }

    public void markAmbiguous(long mailboxId, String key, String error) {
        requiresNew.executeWithoutResult(status -> jdbc.update(
                "UPDATE native_submission SET status='UNKNOWN', last_error=?, updated_at=? " +
                        "WHERE mailbox_id=? AND idempotency_key=?", cap(error, 500), LocalDateTime.now(), mailboxId, key));
    }

    public void markFailed(long mailboxId, String key, String error) {
        requiresNew.executeWithoutResult(status -> jdbc.update(
                "UPDATE native_submission SET status='FAILED', last_error=?, updated_at=? " +
                        "WHERE mailbox_id=? AND idempotency_key=?", cap(error, 500), LocalDateTime.now(), mailboxId, key));
    }

    /**
     * 提交成功后把本地邮件与 Server submission 关联。调用方在本地落地事务内执行，
     * 这里加入当前事务而不是再开 REQUIRES_NEW，避免单连接池等待第二条连接。
     */
    public void bindMail(String serverSubmissionId, long mailId) {
        jdbc.update("UPDATE native_submission SET mail_id=?, updated_at=? WHERE server_submission_id=?",
                mailId, LocalDateTime.now(), serverSubmissionId);
    }

    public Optional<Row> byMail(long mailboxId, long mailId) {
        return jdbc.query("SELECT * FROM native_submission WHERE mailbox_id=? AND mail_id=? " +
                        "ORDER BY id DESC LIMIT 1",
                (rs, row) -> map(rs), mailboxId, mailId).stream().findFirst();
    }

    public Optional<Row> byServerId(long mailboxId, String serverSubmissionId) {
        return jdbc.query("SELECT * FROM native_submission WHERE mailbox_id=? AND server_submission_id=? " +
                "ORDER BY id DESC LIMIT 1", (rs, row) -> map(rs), mailboxId, serverSubmissionId)
                .stream().findFirst();
    }

    /** 用 Server 最新状态回写本地记录。 */
    public void refresh(Row row, NativeServerClient.Submission submission) {
        requiresNew.executeWithoutResult(status -> jdbc.update(
                "UPDATE native_submission SET status=?, recipients=?, recipient_results=?, last_error=?, " +
                        "rfc_message_id=?, updated_at=? WHERE id=?",
                submission.status(), write(submission.recipients()), write(submission.recipientResults()),
                submission.lastError(), submission.rfcMessageId(), LocalDateTime.now(), row.id()));
    }

    /** 永久删除开始时取消该邮箱未完成的 submission 记录（Server 侧提交随邮箱清理）。 */
    public void cancelForMailbox(long mailboxId) {
        requiresNew.executeWithoutResult(status -> jdbc.update(
                "UPDATE native_submission SET status='CANCELLED', updated_at=? " +
                        "WHERE mailbox_id=? AND status IN ('QUEUED','DELIVERING','UNKNOWN')",
                LocalDateTime.now(), mailboxId));
    }

    private String write(Object value) {
        try {
            return value == null ? null : json.writeValueAsString(value);
        } catch (Exception ex) {
            return null;
        }
    }

    private Row map(java.sql.ResultSet rs) throws java.sql.SQLException {
        LocalDateTime submitted = rs.getObject("submitted_at", LocalDateTime.class);
        LocalDateTime updated = rs.getObject("updated_at", LocalDateTime.class);
        // SQLite 驱动对 getObject(Long.class) 读 NULL 会抛 "Bad value for type Long"，
        // 统一用 getLong + wasNull 兼容 MySQL/H2/SQLite 的可空列。
        long rawMailId = rs.getLong("mail_id");
        Long mailId = rs.wasNull() ? null : rawMailId;
        return new Row(rs.getLong("id"), rs.getLong("mailbox_id"), mailId,
                rs.getString("idempotency_key"), rs.getString("server_submission_id"),
                rs.getString("rfc_message_id"), rs.getString("payload_hash"), rs.getString("subject"),
                rs.getString("status"), rs.getString("recipients"),
                rs.getString("recipient_results"), rs.getString("last_error"),
                submitted, updated);
    }

    private static String cap(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    public record Row(long id, long mailboxId, Long mailId, String idempotencyKey,
                      String serverSubmissionId, String rfcMessageId, String payloadHash, String subject,
                      String status, String recipients, String recipientResults, String lastError,
                      LocalDateTime submittedAt, LocalDateTime updatedAt) {
    }
}
