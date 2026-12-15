package com.smartmail.agentkey.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class AccountMailboxDirectory implements MailboxDirectory {

    private final JdbcTemplate jdbc;

    public AccountMailboxDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<MailboxIdentity> find(MailboxRef ref) {
        if (!supported(ref)) {
            return Optional.empty();
        }
        return query(ref, "SELECT a.id, a.user_id, a.provider, a.email FROM mail_account a "
                + "JOIN sys_user u ON u.id = a.user_id WHERE a.id = ? AND u.status = 'ACTIVE' "
                + activeNative(), ref.id());
    }

    @Override
    public Optional<MailboxIdentity> findOwned(Long userId, MailboxRef ref) {
        if (!supported(ref)) {
            return Optional.empty();
        }
        return query(ref, "SELECT a.id, a.user_id, a.provider, a.email FROM mail_account a "
                + "JOIN sys_user u ON u.id = a.user_id "
                + "WHERE a.id = ? AND a.user_id = ? AND u.status = 'ACTIVE' " + activeNative(),
                ref.id(), userId);
    }

    private static boolean supported(MailboxRef ref) {
        return MailboxRef.ACCOUNT.equals(ref.type()) || MailboxRef.NATIVE.equals(ref.type());
    }

    /**
     * 原生邮箱在 PENDING/DELETING 时不得签发或继续使用 Key；地址与邮件身份仍复用 mail_account.id。
     */
    private static String activeNative() {
        return "AND (a.provider <> 'NATIVE' OR EXISTS (SELECT 1 FROM native_mailbox n "
                + "WHERE n.id = a.id AND n.status = 'ACTIVE')) ";
    }

    private Optional<MailboxIdentity> query(MailboxRef ref, String sql, Object... args) {
        List<MailboxIdentity> rows = jdbc.query(sql, (rs, rowNum) -> new MailboxIdentity(
                MailboxRef.of(ref.type(), rs.getLong("id")),
                rs.getLong("user_id"),
                rs.getString("email"),
                rs.getString("provider")
        ), args);
        return rows.stream().findFirst();
    }
}
