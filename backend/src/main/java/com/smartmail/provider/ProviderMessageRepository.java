package com.smartmail.provider;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.Set;

@Repository
class ProviderMessageRepository {
    record Link(String remoteKey, long mailId, String internetMessageId, String threadKey, boolean needsBody) {}

    private final JdbcTemplate jdbc;

    ProviderMessageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Link> byKey(long accountId, String key) {
        return find("remote_key=?", accountId, key);
    }

    Optional<Link> byMail(long accountId, long mailId) {
        return find("mail_id=?", accountId, mailId);
    }

    Optional<Link> byThread(long accountId, String threadKey) {
        return find("thread_key=?", accountId, threadKey);
    }

    Optional<Link> byInternetId(long accountId, String internetMessageId) {
        return find("internet_message_id=?", accountId, internetMessageId);
    }

    Optional<Link> localSubmission(long accountId, String internetMessageId) {
        return find("internet_message_id=? AND remote_key LIKE 'local:%'", accountId, internetMessageId);
    }

    /** 原生邮箱没有远端已读状态，同步时必须跳过所有已缓存消息，避免重置本地已读/星标。 */
    Set<String> allCachedKeys(long accountId) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT remote_key FROM mail_provider_message WHERE account_id=? AND remote_key NOT LIKE 'local:%'",
                String.class, accountId));
    }

    Set<String> newestCachedKeys(long accountId, int limit) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT remote_key FROM mail_provider_message WHERE account_id=? AND remote_key NOT LIKE 'local:%' " +
                        "ORDER BY mail_id DESC LIMIT ?", String.class, accountId, limit));
    }

    Set<String> retryKeys(long accountId) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT remote_key FROM mail_provider_message WHERE account_id=? AND needs_body=TRUE",
                String.class, accountId));
    }

    void insert(long accountId, String remoteKey, long mailId, String internetMessageId, String threadKey) {
        insert(accountId, remoteKey, mailId, internetMessageId, threadKey, false);
    }

    void insert(long accountId, String remoteKey, long mailId, String internetMessageId, String threadKey,
                boolean needsBody) {
        jdbc.update("INSERT INTO mail_provider_message(account_id, remote_key, mail_id, internet_message_id, " +
                        "thread_key, needs_body) VALUES(?, ?, ?, ?, ?, ?)",
                accountId, remoteKey, mailId, internetMessageId, threadKey, needsBody);
    }

    void bodyResolved(long accountId, String remoteKey) {
        jdbc.update("UPDATE mail_provider_message SET needs_body=FALSE WHERE account_id=? AND remote_key=?",
                accountId, remoteKey);
    }

    void bodyNeedsRetry(long accountId, String remoteKey) {
        jdbc.update("UPDATE mail_provider_message SET needs_body=TRUE WHERE account_id=? AND remote_key=?",
                accountId, remoteKey);
    }

    void reconcile(long accountId, String localKey, String remoteKey, String threadKey) {
        jdbc.update("UPDATE mail_provider_message SET remote_key=?, thread_key=? WHERE account_id=? AND remote_key=?",
                remoteKey, threadKey, accountId, localKey);
    }

    void deleteForAccount(long accountId) {
        jdbc.update("DELETE FROM mail_provider_message WHERE account_id=?", accountId);
    }

    private Optional<Link> find(String condition, long accountId, Object value) {
        if (value == null) return Optional.empty();
        return jdbc.query("SELECT remote_key, mail_id, internet_message_id, thread_key, needs_body " +
                        "FROM mail_provider_message WHERE account_id=? AND " + condition + " ORDER BY mail_id LIMIT 1",
                (rs, row) -> new Link(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5)),
                accountId, value).stream().findFirst();
    }
}
