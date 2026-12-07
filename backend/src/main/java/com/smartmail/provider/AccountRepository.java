package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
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

    AccountRepository(JdbcTemplate jdbc, ApiKeyCryptoService crypto) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    List<Map<String, Object>> list(long user) {
        return jdbc.query("SELECT id, provider, email, last_synced_at, sync_error, " +
                        "(credential IS NOT NULL OR provider = 'NATIVE') AS connected, " +
                        "preset, imap_host, imap_port, imap_security, smtp_host, smtp_port, smtp_security " +
                        "FROM mail_account WHERE user_id = ? ORDER BY id",
                (rs, row) -> {
                    var item = new java.util.LinkedHashMap<String, Object>();
                    item.put("id", rs.getLong("id"));
                    item.put("provider", rs.getString("provider"));
                    item.put("email", rs.getString("email"));
                    item.put("lastSyncedAt", rs.getObject("last_synced_at", java.time.LocalDateTime.class));
                    item.put("connected", rs.getBoolean("connected"));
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
        return accounts("WHERE id = ? AND user_id = ?" + (lock ? " FOR UPDATE" : ""), id, user)
                .stream().findFirst().orElseThrow(() -> new BusinessException(404, "邮箱账号不存在"));
    }

    List<MailProvider.Account> due() {
        // 原生邮箱只在 ACTIVE 时参与定时同步；PENDING/DELETING 由用户操作或删除流程处理。
        return accounts("WHERE credential IS NOT NULL OR (provider = 'NATIVE' AND EXISTS (" +
                "SELECT 1 FROM native_mailbox n WHERE n.id = mail_account.id AND n.status = 'ACTIVE')) " +
                "ORDER BY last_attempt_at ASC, id LIMIT 20");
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
        String encrypted = crypto.encryptExact(secret);
        // The caller resets the UID cursor only when the upstream server actually changed.
        String reset = resetCursor ? "sync_cursor = NULL, " : "";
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
                (rs, row) -> new MailProvider.Account(rs.getLong("id"), rs.getLong("user_id"),
                        rs.getString("provider"), rs.getString("email"), crypto.decrypt(rs.getString("credential")),
                        rs.getString("sync_cursor"), rs.getLong("revision"), settings(rs)), args);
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
