package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Repository
class AccountRepository {
    private static final String COLUMNS = "id, user_id, provider, email, credential, sync_cursor, revision";
    private final JdbcTemplate jdbc;
    private final ApiKeyCryptoService crypto;

    AccountRepository(JdbcTemplate jdbc, ApiKeyCryptoService crypto) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    List<Map<String, Object>> list(long user) {
        return jdbc.query("SELECT id, provider, email, last_synced_at, sync_error, " +
                        "(credential IS NOT NULL OR provider = 'NATIVE') AS connected " +
                        "FROM mail_account WHERE user_id = ? ORDER BY id",
                (rs, row) -> {
                    var item = new java.util.LinkedHashMap<String, Object>();
                    item.put("id", rs.getLong("id"));
                    item.put("provider", rs.getString("provider"));
                    item.put("email", rs.getString("email"));
                    item.put("lastSyncedAt", rs.getObject("last_synced_at", java.time.LocalDateTime.class));
                    item.put("connected", rs.getBoolean("connected"));
                    item.put("syncError", rs.getString("sync_error"));
                    return item;
                }, user);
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
        String encrypted = crypto.encryptExact(secret);
        jdbc.update("INSERT INTO mail_account(user_id, provider, email, credential) VALUES(?, ?, ?, ?) " +
                        "ON DUPLICATE KEY UPDATE credential = ?, sync_error = NULL, revision = revision + 1",
                user, provider, email, encrypted, encrypted);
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
                        rs.getString("sync_cursor"), rs.getLong("revision")), args);
    }
}
