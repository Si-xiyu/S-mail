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
        if (!MailboxRef.ACCOUNT.equals(ref.type())) {
            return Optional.empty();
        }
        return query("SELECT id, user_id, provider, email FROM mail_account WHERE id = ?", ref.id());
    }

    @Override
    public Optional<MailboxIdentity> findOwned(Long userId, MailboxRef ref) {
        if (!MailboxRef.ACCOUNT.equals(ref.type())) {
            return Optional.empty();
        }
        return query("SELECT id, user_id, provider, email FROM mail_account WHERE id = ? AND user_id = ?",
                ref.id(), userId);
    }

    private Optional<MailboxIdentity> query(String sql, Object... args) {
        List<MailboxIdentity> rows = jdbc.query(sql, (rs, rowNum) -> new MailboxIdentity(
                MailboxRef.account(rs.getLong("id")),
                rs.getLong("user_id"),
                rs.getString("email"),
                rs.getString("provider")
        ), args);
        return rows.stream().findFirst();
    }
}
