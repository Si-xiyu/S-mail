package com.smartmail.mailbox.mapper;

import com.smartmail.common.storage.StorageDialect;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Read-only queries that back the account-level mailbox tree. Accounts and their
 * per-folder counts are fetched with exactly two queries: one ordered account list
 * and one grouped aggregate, never one scan per account.
 */
@Repository
public class MailboxTreeRepository {
    private final JdbcTemplate jdbc;
    private final StorageDialect dialect;

    public MailboxTreeRepository(JdbcTemplate jdbc, StorageDialect dialect) {
        this.jdbc = jdbc;
        this.dialect = dialect;
    }

    /**
     * SQLite 配置档不保存上游凭证，历史 credential 行也不能显示为已连接。
     * 这里与 {@code AccountRepository} 使用同一判定口径，避免账号列表与邮箱树不一致。
     */
    public List<AccountRow> listAccounts(long userId) {
        boolean credentialStorageAllowed = dialect.allowsUpstreamCredentialStorage();
        return jdbc.query("""
                SELECT a.id AS account_id, a.provider, a.email, a.preset,
                       n.display_name, n.status AS native_status,
                       CASE WHEN a.credential IS NULL THEN 0 ELSE 1 END AS has_credential
                FROM mail_account a
                LEFT JOIN native_mailbox n ON n.id = a.id
                WHERE a.user_id = ?
                  AND (UPPER(a.provider) <> 'NATIVE' OR UPPER(n.status) NOT IN ('PENDING', 'DELETING'))
                ORDER BY a.id
                """, (rs, rowNum) -> new AccountRow(
                rs.getLong("account_id"),
                rs.getString("provider"),
                rs.getString("email"),
                rs.getString("preset"),
                rs.getString("display_name"),
                credentialStorageAllowed && rs.getBoolean("has_credential"),
                rs.getString("native_status")), userId);
    }

    public List<FolderCount> countFolders(long userId) {
        return jdbc.query("""
                SELECT account_id, folder, UPPER(folder) AS folder_upper, COUNT(*) AS total,
                       SUM(CASE WHEN read_flag = FALSE THEN 1 ELSE 0 END) AS unread
                FROM mailbox_item
                WHERE user_id = ?
                  AND account_id IS NOT NULL
                  AND deleted_flag = FALSE
                GROUP BY account_id, folder, UPPER(folder)
                ORDER BY account_id, folder
                """, (rs, rowNum) -> new FolderCount(
                rs.getLong("account_id"),
                rs.getString("folder"),
                rs.getString("folder_upper"),
                rs.getLong("total"),
                rs.getLong("unread")), userId);
    }

    public record AccountRow(long accountId, String provider, String email, String preset, String displayName,
                             boolean hasCredential, String nativeStatus) {
    }

    public record FolderCount(long accountId, String folder, String folderUpper, long total, long unread) {
    }
}
