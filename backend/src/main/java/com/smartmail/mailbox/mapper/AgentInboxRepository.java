package com.smartmail.mailbox.mapper;

import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mailbox.entity.MailboxItem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Single-statement aggregate feed behind the Agent Mail "All" inbox.
 *
 * <p>The scope is narrowed to the current user's ACTIVE native inboxes in two
 * derived tables inside one statement: one returns the page, the other the exact
 * total. Both are built from the same {@link #SCOPE} text, so they cannot fall out
 * of sync. Reading a page therefore no longer scans each address through its own
 * {@code OFFSET}; adding or removing a row in one address while another is being
 * read can no longer shift another address's window and hide an item.</p>
 *
 * <p>The SQL only uses constructs supported by H2 (MODE=MySQL), MySQL 8 and
 * SQLite: derived tables, boolean literals and {@code LIMIT ? OFFSET ?}. A CTE
 * chain was avoided on purpose because H2 2.x evaluates a parameterized CTE
 * referenced by a second CTE as empty, which silently turned the total into 0.
 * The outer {@code LEFT JOIN} keeps one row carrying {@code total} when the
 * requested page is empty, so an out-of-range page still reports the accurate
 * total.</p>
 */
@Repository
public class AgentInboxRepository {

    private static final String SCOPE = """
            FROM mailbox_item i
            JOIN mail_account a
              ON a.id = i.account_id AND a.user_id = i.user_id
            JOIN native_mailbox n
              ON n.id = a.id AND n.user_id = a.user_id
            WHERE i.user_id = ?
              AND UPPER(i.folder) = 'INBOX'
              AND i.deleted_flag = FALSE
              AND UPPER(a.provider) = 'NATIVE'
              AND UPPER(n.status) = 'ACTIVE'
              %s
            """;

    private static final String QUERY = """
            SELECT c.total, p.id, p.received_at, p.source_email,
                   i.user_id, i.mail_id, i.account_id,
                   i.folder, i.read_flag, i.star_flag, i.priority,
                   m.sender_email, m.subject, m.content_text, m.has_attachment
            FROM (
                SELECT COUNT(*) AS total
                %s
            ) c
            LEFT JOIN (
                SELECT i.id, i.received_at, a.email AS source_email
                %s
                ORDER BY i.received_at DESC, i.id DESC
                LIMIT ? OFFSET ?
            ) p ON 1 = 1
            LEFT JOIN mailbox_item i ON i.id = p.id
            LEFT JOIN mail_message m ON m.id = i.mail_id
            ORDER BY p.received_at DESC, p.id DESC
            """;

    private final JdbcTemplate jdbc;

    public AgentInboxRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public InboxPage list(long userId, Long accountId, long limit, long offset) {
        String scope = SCOPE.formatted(accountId == null ? "" : "AND a.id = ?");
        String sql = QUERY.formatted(scope, scope);

        List<Object> parameters = new ArrayList<>();
        parameters.add(userId);
        if (accountId != null) {
            parameters.add(accountId);
        }
        parameters.add(userId);
        if (accountId != null) {
            parameters.add(accountId);
        }
        parameters.add(limit);
        parameters.add(offset);

        return jdbc.query(sql, rs -> {
            List<InboxRow> records = new ArrayList<>();
            long total = 0;
            while (rs.next()) {
                total = rs.getLong("total");
                long id = rs.getLong("id");
                // The count row survives even when OFFSET skips every scoped item.
                if (rs.wasNull()) {
                    continue;
                }
                records.add(new InboxRow(toItem(rs, id), toMessage(rs)));
            }
            return new InboxPage(records, total);
        }, parameters.toArray());
    }

    private static MailboxItem toItem(ResultSet rs, long id) throws SQLException {
        MailboxItem item = new MailboxItem();
        item.setId(id);
        item.setUserId(rs.getLong("user_id"));
        item.setMailId(rs.getLong("mail_id"));
        item.setAccountId(rs.getLong("account_id"));
        item.setAccountEmail(rs.getString("source_email"));
        item.setFolder(rs.getString("folder"));
        item.setReadFlag(rs.getBoolean("read_flag"));
        item.setStarFlag(rs.getBoolean("star_flag"));
        item.setPriority(rs.getString("priority"));
        String receivedAt = rs.getString("received_at");
        if (receivedAt != null) {
            item.setReceivedAt(LocalDateTime.parse(receivedAt.replace(' ', 'T')));
        }
        return item;
    }

    private static MailMessage toMessage(ResultSet rs) throws SQLException {
        MailMessage message = new MailMessage();
        message.setSenderEmail(rs.getString("sender_email"));
        message.setSubject(rs.getString("subject"));
        message.setContentText(rs.getString("content_text"));
        message.setHasAttachment(rs.getBoolean("has_attachment"));
        return message;
    }

    public record InboxPage(List<InboxRow> records, long total) {
    }

    public record InboxRow(MailboxItem item, MailMessage message) {
    }
}
