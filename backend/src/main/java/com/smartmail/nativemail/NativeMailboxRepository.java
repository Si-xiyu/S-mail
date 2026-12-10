package com.smartmail.nativemail;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.storage.StorageDialect;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 原生邮箱的 Core 侧持久化。id 与 mail_account.id 相同，保证工作台、Key、审批共用一个邮箱身份。
 */
@Repository
public class NativeMailboxRepository {
    private static final int CHUNK = 500;

    private final JdbcTemplate jdbc;
    private final StorageDialect dialect;

    NativeMailboxRepository(JdbcTemplate jdbc, StorageDialect dialect) {
        this.jdbc = jdbc;
        this.dialect = dialect;
    }

    // ------------------------------------------------------------------ mailbox rows

    public long insertAccount(long userId, String email) {
        try {
            jdbc.update("INSERT INTO mail_account(user_id, provider, email, credential, revision) " +
                    "VALUES(?, 'NATIVE', ?, NULL, 0)", userId, email);
        } catch (DuplicateKeyException ex) {
            throw new NativeConflictException("该地址已存在邮箱记录");
        }
        return jdbc.queryForObject("SELECT id FROM mail_account WHERE user_id=? AND provider='NATIVE' AND email=?",
                Long.class, userId, email);
    }

    public void insertPending(long accountId, long userId, String address, String localPart, String displayName) {
        // 显式写本地 ISO 时间，与其它表由应用写入的时间保持一致；SQLite 的列默认值是 UTC。
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO native_mailbox(id, user_id, address, local_part, display_name, " +
                        "server_generation, status, active_address, created_at, updated_at) " +
                        "VALUES(?, ?, ?, ?, ?, 0, 'PENDING', ?, ?, ?)",
                accountId, userId, address, localPart, displayName, address, now, now);
    }

    public Optional<Row> findById(long id) {
        return jdbc.query("SELECT * FROM native_mailbox WHERE id=?", (rs, row) -> map(rs), id)
                .stream().findFirst();
    }

    public Optional<Row> findByAccountId(long accountId) {
        return findById(accountId);
    }

    /** 地址当前被活动/待创建/删除中的邮箱占用。墓碑和失败记录不占用。 */
    public Optional<Row> findByActiveAddress(String address) {
        return jdbc.query("SELECT * FROM native_mailbox WHERE active_address=?",
                (rs, row) -> map(rs), address.toLowerCase(Locale.ROOT)).stream().findFirst();
    }

    public List<Row> listByUser(long userId) {
        return jdbc.query("SELECT * FROM native_mailbox WHERE user_id=? AND status IN ('PENDING','ACTIVE','DELETING') " +
                "ORDER BY id DESC", (rs, row) -> map(rs), userId);
    }

    /** 只有 PENDING 行可以转 ACTIVE，防止删除/重建并发把墓碑改回活动邮箱。 */
    public int markActive(long id, String serverMailboxId, int generation, String displayName) {
        return jdbc.update("UPDATE native_mailbox SET status='ACTIVE', server_mailbox_id=?, server_generation=?, " +
                        "display_name=?, updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='PENDING'",
                serverMailboxId, generation, displayName, id);
    }

    public void markDeleting(long id) {
        jdbc.update("UPDATE native_mailbox SET status='DELETING', updated_at=CURRENT_TIMESTAMP " +
                "WHERE id=? AND status<>'DELETED'", id);
        // 让正在进行的 Provider 同步在提交事务时看到 revision 变化而放弃写入。
        jdbc.update("UPDATE mail_account SET revision=revision+1 WHERE id=? AND provider='NATIVE'", id);
    }

    /** 在删除最终清理事务中锁定邮箱账号行，与同步的 FOR UPDATE 串行化。 */
    public void lockAccount(long id) {
        jdbc.query("SELECT id FROM mail_account WHERE id=?" + dialect.forUpdateClause(),
                (rs, row) -> rs.getLong(1), id);
    }

    public int markDeleted(long id, int purgedMails) {
        return jdbc.update("UPDATE native_mailbox SET status='DELETED', active_address=NULL, purged_mails=?, " +
                "deleted_at=CURRENT_TIMESTAMP, updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='DELETING'",
                purgedMails, id);
    }

    /** 在最终清理事务内锁定原生邮箱行并读取当前状态。 */
    public String lockRow(long id) {
        var rows = jdbc.query("SELECT status FROM native_mailbox WHERE id=?" + dialect.forUpdateClause(),
                (rs, row) -> rs.getString(1), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Serializes creation of Key and approval records with native mailbox deletion. */
    public void requireWritableIfNative(long id) {
        String status = lockRow(id);
        if (status != null && !"ACTIVE".equals(status)) {
            throw new BusinessException(409, "原生邮箱已关闭或正在删除");
        }
    }

    public void setServerMailboxId(long id, String serverMailboxId, int generation) {
        jdbc.update("UPDATE native_mailbox SET server_mailbox_id=?, server_generation=? " +
                        "WHERE id=? AND status IN ('PENDING','DELETING')",
                serverMailboxId, generation, id);
    }

    public void deleteAccountAndRow(long id) {
        jdbc.update("DELETE FROM mail_account WHERE id=? AND provider='NATIVE'", id);
    }

    /** 创建被服务端明确拒绝时，删除本次占位行；不保留墓碑。 */
    public void deletePendingRow(long id) {
        jdbc.update("DELETE FROM native_mailbox WHERE id=? AND status='PENDING'", id);
        jdbc.update("DELETE FROM mail_account WHERE id=? AND provider='NATIVE'", id);
    }

    public void addClosed(long id, int revokedKeys, int cancelledApprovals) {
        if (revokedKeys == 0 && cancelledApprovals == 0) return;
        jdbc.update("UPDATE native_mailbox SET closed_keys=closed_keys+?, " +
                        "closed_approvals=closed_approvals+?, updated_at=CURRENT_TIMESTAMP WHERE id=?",
                revokedKeys, cancelledApprovals, id);
    }

    // ------------------------------------------------------------------ cleanup

    /** 该邮箱在本地缓存过的邮件 ID（邮箱条目与 Provider 映射的并集）。 */
    public List<Long> listMailIds(long accountId) {
        return jdbc.queryForList("SELECT mail_id FROM mailbox_item WHERE account_id=? " +
                "UNION SELECT mail_id FROM mail_provider_message WHERE account_id=?", Long.class, accountId, accountId);
    }

    public List<String> listAttachmentPaths(Collection<Long> mailIds) {
        if (mailIds.isEmpty()) return List.of();
        List<String> result = new ArrayList<>();
        for (List<Long> chunk : chunks(mailIds)) {
            result.addAll(jdbc.queryForList("SELECT storage_path FROM mail_attachment WHERE mail_id IN (" +
                    placeholders(chunk.size()) + ")", String.class, chunk.toArray()));
        }
        return result;
    }

    public void hideItems(long accountId) {
        jdbc.update("UPDATE mailbox_item SET deleted_flag=TRUE, updated_at=CURRENT_TIMESTAMP WHERE account_id=?",
                accountId);
    }

    /** 在一个调用方事务内清除该邮箱的邮件、附件元数据、条目、分类与 AI 结果。 */
    public void deleteMailData(long accountId, Collection<Long> mailIds) {
        for (List<Long> chunk : chunks(mailIds)) {
            deleteIn("ai_analysis_task", "mail_id", chunk);
            deleteIn("mail_ai_result", "mail_id", chunk);
            deleteIn("mail_category_assignment", "mail_id", chunk);
            deleteIn("mailbox_item", "mail_id", chunk);
            deleteIn("mail_attachment", "mail_id", chunk);
            deleteIn("pending_attachment", "bound_mail_id", chunk);
            deleteIn("mail_recipient", "mail_id", chunk);
            deleteIn("mail_provider_message", "mail_id", chunk);
            deleteIn("mail_message", "id", chunk);
        }
        // 兜底：没有 provider 映射的本地条目/映射也一并清除。
        jdbc.update("DELETE FROM mailbox_item WHERE account_id=?", accountId);
        jdbc.update("DELETE FROM mail_provider_message WHERE account_id=?", accountId);
    }

    private void deleteIn(String table, String column, List<Long> ids) {
        jdbc.update("DELETE FROM " + table + " WHERE " + column + " IN (" + placeholders(ids.size()) + ")",
                ids.toArray());
    }

    private static List<List<Long>> chunks(Collection<Long> ids) {
        List<Long> all = new ArrayList<>(ids);
        List<List<Long>> result = new ArrayList<>();
        for (int index = 0; index < all.size(); index += CHUNK) {
            result.add(all.subList(index, Math.min(index + CHUNK, all.size())));
        }
        return result;
    }

    private static String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private Row map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Row(rs.getLong("id"), rs.getLong("user_id"), rs.getString("address"),
                rs.getString("local_part"), rs.getString("display_name"), rs.getString("server_mailbox_id"),
                rs.getInt("server_generation"), rs.getString("status"), rs.getInt("closed_keys"),
                rs.getInt("closed_approvals"), rs.getInt("purged_mails"),
                timestamp(rs, "created_at"), timestamp(rs, "deleted_at"));
    }

    private static LocalDateTime timestamp(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        // 统一用 JDBC 4.2 的 LocalDateTime 读取：SQLite 以 ISO 文本存时间，
        // getTimestamp 只接受空格分隔的旧格式，getObject 对 MySQL/H2/SQLite 都可用。
        return rs.getObject(column, LocalDateTime.class);
    }

    public record Row(long id, long userId, String address, String localPart, String displayName,
                      String serverMailboxId, int serverGeneration, String status,
                      int closedKeys, int closedApprovals, int purgedMails,
                      LocalDateTime createdAt, LocalDateTime deletedAt) {
        public boolean active() {
            return "ACTIVE".equals(status);
        }

        public boolean deleting() {
            return "DELETING".equals(status);
        }

        public boolean deleted() {
            return "DELETED".equals(status);
        }
    }

    /** 地址已被占用或本地状态冲突。由生命周期服务转换成对外 409。 */
    public static class NativeConflictException extends RuntimeException {
        public NativeConflictException(String message) {
            super(message);
        }
    }
}
