package com.smartmail.mailbox.mapper;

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

    public MailboxTreeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<AccountRow> listAccounts(long userId) {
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
                rs.getBoolean("has_credential"),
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
