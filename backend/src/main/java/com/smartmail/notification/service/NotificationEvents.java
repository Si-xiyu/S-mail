package com.smartmail.notification.service;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

@Service
public class NotificationEvents {
    private static final String SOURCES = """
            SELECT 'connection-failure' AS kind, id AS source_id,
                   SUBSTRING(CAST(last_attempt_at AS CHAR(32)), 1, 10) AS group_key,
                   0 AS audit_id, REPLACE(TRIM(CAST(last_attempt_at AS CHAR(32))), ' ', 'T') AS event_time,
                   email AS account_email
              FROM mail_account
             WHERE user_id = ? AND TRIM(sync_error) <> '' AND last_attempt_at IS NOT NULL
            UNION ALL
            SELECT 'security-access', key_id, action, MIN(id),
                   MAX(REPLACE(TRIM(CAST(created_at AS CHAR(32))), ' ', 'T')), NULL
              FROM agent_access_audit
             WHERE user_id = ? AND decision = 'DENY' AND key_id IS NOT NULL
             GROUP BY key_id, action
            """;

    private static final String EVENTS = """
            WITH sources AS (%s)
            SELECT e.*, COALESCE(s.progress, 0) AS progress
              FROM sources e
              LEFT JOIN notification_state s
                ON s.user_id = ? AND s.kind = e.kind AND s.source_id = e.source_id AND s.group_key = e.group_key
            """.formatted(SOURCES);

    private final JdbcTemplate jdbc;

    public NotificationEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public EventPage list(String category, long offset, int limit) {
        long userId = UserContext.requireUserId();
        if (!List.of("all", "connection-failure", "security-access").contains(category)
                || offset < 0 || limit < 1 || limit > 100) {
            throw new BusinessException("无效通知筛选条件");
        }
        String filter = " WHERE (? = 'all' OR e.kind = ?)";
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM (" + SOURCES + ") e" + filter,
                Long.class, userId, userId, category, category);
        List<Event> events = jdbc.query(EVENTS + filter
                        + " ORDER BY e.event_time DESC, e.kind, e.source_id, e.audit_id LIMIT ? OFFSET ?",
                (row, index) -> event(row), userId, userId, userId, category, category,
                limit, offset);
        return new EventPage(events, total);
    }

    public Event mark(String id, State state) {
        long userId = UserContext.requireUserId();
        if (state == null || state == State.UNREAD) throw new BusinessException("无效通知状态");

        String[] parts = id.split(":", -1);
        List<StoredEvent> matches = List.of();
        if (parts.length == 2 && parts[0].equals("deny") && parts[1].matches("[0-9]{1,19}")) {
            matches = jdbc.query(EVENTS + " WHERE e.kind = 'security-access' AND TRIM(CAST(e.audit_id AS CHAR(32))) = ?",
                    (row, index) -> storedEvent(row), userId, userId, userId, parts[1]);
        } else if (parts.length == 3 && parts[0].equals("sync") && parts[1].matches("[0-9]{1,19}")
                && parts[2].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            matches = jdbc.query(EVENTS + """
                     WHERE e.kind = 'connection-failure'
                       AND TRIM(CAST(e.source_id AS CHAR(32))) = ? AND e.group_key = ?
                    """, (row, index) -> storedEvent(row), userId, userId, userId, parts[1], parts[2]);
        }
        if (matches.isEmpty()) throw new BusinessException(404, "通知不存在");
        StoredEvent match = matches.get(0);
        if (match.event().state().ordinal() < state.ordinal()) {
            saveProgress(userId, match, state);
        }
        int progress = readProgress(userId, match).get(0);
        Event event = match.event();
        return new Event(event.id(), event.category(), event.accountEmail(), event.keyId(), event.action(),
                event.occurredAt(), State.values()[progress]);
    }

    private void saveProgress(long userId, StoredEvent match, State state) {
        if (match.event().state() == State.UNREAD) {
            try {
                jdbc.update("""
                        INSERT INTO notification_state (user_id, kind, source_id, group_key, progress)
                        VALUES (?, ?, ?, ?, ?)
                        """, userId, match.event().category(), match.sourceId(), match.groupKey(), state.ordinal());
                return;
            } catch (DataAccessException race) {
                // A simultaneous first update may have inserted the row, including on drivers without duplicate-key translation.
                if (readProgress(userId, match).isEmpty()) throw race;
            }
        }
        jdbc.update("""
                UPDATE notification_state SET progress = ?
                WHERE user_id = ? AND kind = ? AND source_id = ? AND group_key = ? AND progress < ?
                """, state.ordinal(), userId, match.event().category(), match.sourceId(), match.groupKey(), state.ordinal());
    }

    private List<Integer> readProgress(long userId, StoredEvent match) {
        return jdbc.queryForList("""
                SELECT progress FROM notification_state WHERE user_id = ? AND kind = ? AND source_id = ? AND group_key = ?
                """, Integer.class, userId, match.event().category(), match.sourceId(), match.groupKey());
    }

    private static StoredEvent storedEvent(ResultSet row) throws SQLException {
        return new StoredEvent(event(row), row.getLong("source_id"), row.getString("group_key"));
    }

    private static Event event(ResultSet row) throws SQLException {
        String category = row.getString("kind");
        long sourceId = row.getLong("source_id");
        String group = row.getString("group_key");
        String time = row.getString("event_time");
        State state = State.values()[row.getInt("progress")];
        if (category.equals("connection-failure")) {
            return new Event("sync:" + sourceId + ":" + group, category, row.getString("account_email"),
                    null, null, time, state);
        }
        String action = switch (group) {
            case "AUTHENTICATE", "READ_LIST", "READ_SEARCH", "READ_DETAIL", "READ_ATTACHMENT",
                 "KEY_SELF", "KEY_VERIFY", "KEY_ISSUE", "KEY_LIST", "KEY_REVOKE", "KEY_REVOKE_ALL" -> group;
            default -> "OTHER";
        };
        return new Event("deny:" + row.getLong("audit_id"), category, null, Long.toString(sourceId),
                action, time, state);
    }

    private record StoredEvent(Event event, long sourceId, String groupKey) {}

    public enum State { UNREAD, READ, HANDLED }

    public record Event(String id, String category, String accountEmail, String keyId, String action,
                        String occurredAt, State state) {}

    public record EventPage(List<Event> records, long total) {}
}
