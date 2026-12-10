package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.common.storage.StorageDialect;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

@Repository
class AccountRepository {
    private static final String COLUMNS = "id, user_id, provider, email, credential, sync_cursor, revision, " +
            "preset, imap_host, imap_port, imap_security, smtp_host, smtp_port, smtp_security";
    private final JdbcTemplate jdbc;
    private final ApiKeyCryptoService crypto;
    private final StorageDialect dialect;

    AccountRepository(JdbcTemplate jdbc, ApiKeyCryptoService crypto, StorageDialect dialect) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.dialect = dialect;
    }

    List<Map<String, Object>> list(long user) {
        return jdbc.query("SELECT id, provider, email, last_synced_at, sync_error, " +
                        "(credential IS NOT NULL OR provider = 'NATIVE') AS connected, " +
                        "preset, imap_host, imap_port, imap_security, smtp_host, smtp_port, smtp_security " +
                        "FROM mail_account WHERE user_id = ? ORDER BY id",
                (rs, row) -> {
                    var item = new java.util.LinkedHashMap<String, Object>();
                    String provider = rs.getString("provider");
                    boolean credentialConnected = rs.getBoolean("connected");
                    item.put("id", rs.getLong("id"));
                    item.put("provider", provider);
                    item.put("email", rs.getString("email"));
                    item.put("lastSyncedAt", rs.getObject("last_synced_at", java.time.LocalDateTime.class));
                    // SQLite 客户端不保存上游凭据，历史 credential 行也不能再显示为已连接。
                    item.put("connected", dialect.allowsUpstreamCredentialStorage()
                            ? credentialConnected
                            : "NATIVE".equalsIgnoreCase(provider));
                    item.put("syncError", rs.getString("sync_error"));
                    item.put("preset", rs.getString("preset"));
                    item.put("imapHost", rs.getString("imap_host"));
                    item.put("imapPort", (Integer) rs.getObject("imap_port"));
                    item.put("imapSecurity", rs.getString("imap_security"));
                    item.put("smtpHost", rs.getString("smtp_host"));
                    item.put("smtpPort", (Integer) rs.getObject("smtp_port"));
                    item.put("smtpSecurity", rs.getString("smtp_security"));
                    return item;
                }, user);
    }

    java.util.Optional<MailProvider.Account> find(long user, String provider, String email) {
        return accounts("WHERE user_id = ? AND provider = ? AND email = ?", user, provider, email)
                .stream().findFirst();
    }

    MailProvider.Account require(long user, long id, boolean lock) {
        return accounts("WHERE id = ? AND user_id = ?" + (lock ? dialect.forUpdateClause() : ""), id, user)
                .stream().findFirst().orElseThrow(() -> new BusinessException(404, "邮箱账号不存在"));
    }

    List<MailProvider.Account> due() {
        // 原生邮箱只在 ACTIVE 时参与定时同步；PENDING/DELETING 由用户操作或删除流程处理。
        // SQLite 客户端不保存上游凭据，历史 credential 行也不能再触发本地同步。
        String nativeDue = "provider = 'NATIVE' AND EXISTS (" +
                "SELECT 1 FROM native_mailbox n WHERE n.id = mail_account.id AND n.status = 'ACTIVE')";
        String where = dialect.allowsUpstreamCredentialStorage()
                ? "WHERE credential IS NOT NULL OR (" + nativeDue + ") "
                : "WHERE " + nativeDue + " ";
        return accounts(where + "ORDER BY last_attempt_at ASC, id LIMIT 20");
    }

    @Transactional
    long bind(long user, String provider, String email, String secret) {
        return bind(user, provider, email, secret, null, false);
    }

    @Transactional
    long bind(long user, String provider, String email, String secret, ImapSmtpSettings settings) {
        return bind(user, provider, email, secret, settings, false);
    }

    @Transactional
    long bind(long user, String provider, String email, String secret, ImapSmtpSettings settings,
              boolean resetCursor) {
        // 客户端 SQLite 不落地上游 Gmail OAuth / IMAP / SMTP 凭证；服务端委托与系统
        // 钥匙串契约尚未实现，这里拒绝写入，避免把明文/密文误存进本地库。
        if (secret != null && !secret.isBlank() && !dialect.allowsUpstreamCredentialStorage()) {
            throw new BusinessException(409, "客户端 SQLite 配置档不保存上游邮箱凭证，请在服务端完成邮箱接入");
        }
        String encrypted = crypto.encryptExact(secret);
        // The caller resets the UID cursor only when the upstream server actually changed.
        String reset = resetCursor ? "sync_cursor = NULL, " : "";
        if (dialect.isSqlite()) {
            // SQLite 的 upsert 语法，参数只绑定 INSERT 的 11 列。
            jdbc.update("INSERT INTO mail_account(user_id, provider, email, credential, preset, imap_host, imap_port, " +
                            "imap_security, smtp_host, smtp_port, smtp_security) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                            "ON CONFLICT(user_id, provider, email) DO UPDATE SET " +
                            "credential = excluded.credential, preset = excluded.preset, " +
                            "imap_host = excluded.imap_host, imap_port = excluded.imap_port, " +
                            "imap_security = excluded.imap_security, smtp_host = excluded.smtp_host, " +
                            "smtp_port = excluded.smtp_port, smtp_security = excluded.smtp_security, " + reset +
                            "sync_error = NULL, revision = revision + 1",
                    user, provider, email, encrypted,
                    settings == null ? null : settings.preset(),
                    settings == null ? null : settings.imapHost(),
                    settings == null ? null : settings.imapPort(),
                    settings == null ? null : settings.imapSecurity(),
                    settings == null ? null : settings.smtpHost(),
                    settings == null ? null : settings.smtpPort(),
                    settings == null ? null : settings.smtpSecurity());
        } else {
            jdbc.update("INSERT INTO mail_account(user_id, provider, email, credential, preset, imap_host, imap_port, " +
                            "imap_security, smtp_host, smtp_port, smtp_security) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                            "ON DUPLICATE KEY UPDATE credential = ?, preset = ?, imap_host = ?, imap_port = ?, " +
                            "imap_security = ?, smtp_host = ?, smtp_port = ?, smtp_security = ?, " + reset +
                            "sync_error = NULL, revision = revision + 1",
                    user, provider, email, encrypted,
                    settings == null ? null : settings.preset(),
                    settings == null ? null : settings.imapHost(),
                    settings == null ? null : settings.imapPort(),
                    settings == null ? null : settings.imapSecurity(),
                    settings == null ? null : settings.smtpHost(),
                    settings == null ? null : settings.smtpPort(),
                    settings == null ? null : settings.smtpSecurity(),
                    encrypted,
                    settings == null ? null : settings.preset(),
                    settings == null ? null : settings.imapHost(),
                    settings == null ? null : settings.imapPort(),
                    settings == null ? null : settings.imapSecurity(),
                    settings == null ? null : settings.smtpHost(),
                    settings == null ? null : settings.smtpPort(),
                    settings == null ? null : settings.smtpSecurity());
        }
        return jdbc.queryForObject("SELECT id FROM mail_account WHERE user_id=? AND provider=? AND email=?",
                Long.class, user, provider, email);
    }

    @Transactional
    String remove(long user, long id) {
        var account = require(user, id, true);
        jdbc.update("UPDATE mail_account SET credential=NULL, sync_error=NULL, revision=revision+1 WHERE id=? AND user_id=?", id, user);
        return account.secret();
    }

    void progress(long id, String cursor) {
        jdbc.update("UPDATE mail_account SET sync_cursor=?, revision=revision+1, last_synced_at=CURRENT_TIMESTAMP, " +
                "last_attempt_at=CURRENT_TIMESTAMP, sync_error=NULL WHERE id=?", cursor, id);
    }

    void pinSettings(long id, ImapSmtpSettings settings) {
        if (settings == null) return;
        jdbc.update("UPDATE mail_account SET preset=?, imap_host=?, imap_port=?, imap_security=?, smtp_host=?, " +
                        "smtp_port=?, smtp_security=? WHERE id=?",
                settings.preset(), settings.imapHost(), settings.imapPort(), settings.imapSecurity(),
                settings.smtpHost(), settings.smtpPort(), settings.smtpSecurity(), id);
    }

    void bumpRevision(long id) {
        jdbc.update("UPDATE mail_account SET revision=revision+1 WHERE id=?", id);
    }

    void failure(long id, String reason) {
        jdbc.update("UPDATE mail_account SET last_attempt_at=CURRENT_TIMESTAMP, sync_error=? WHERE id=?", reason, id);
    }

    private List<MailProvider.Account> accounts(String where, Object... args) {
        return jdbc.query("SELECT " + COLUMNS + " FROM mail_account " + where,
                (rs, row) -> {
                    // SQLite 客户端屏蔽历史凭证：不读出、不解密，也不允许被上游连接复用。
                    String secret = dialect.allowsUpstreamCredentialStorage()
                            ? crypto.decrypt(rs.getString("credential"))
                            : null;
                    return new MailProvider.Account(rs.getLong("id"), rs.getLong("user_id"),
                            rs.getString("provider"), rs.getString("email"), secret,
                            rs.getString("sync_cursor"), rs.getLong("revision"), settings(rs));
                }, args);
    }

    private static ImapSmtpSettings settings(ResultSet rs) throws SQLException {
        String imapHost = rs.getString("imap_host");
        String smtpHost = rs.getString("smtp_host");
        if (imapHost == null || smtpHost == null) return null;
        return new ImapSmtpSettings(
                rs.getString("preset"),
                imapHost,
                rs.getInt("imap_port"),
                rs.getString("imap_security"),
                smtpHost,
                rs.getInt("smtp_port"),
                rs.getString("smtp_security"));
    }
}
