package com.smartmail.nativemail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/**
 * A03/A04 尚未提供集成实现时的兜底钩子，按两个工作包的实际表结构撤销 Key、取消未执行审批，
 * 并清理审批引用的待绑定附件。生产集成应注册调用 A03/A04 服务的 {@link MailboxAuthorityHook}，
 * 并把本实现放在其后（{@code @Order} 100），以复用附件清理和审计语义。
 */
@Component
@Order(100)
public class JdbcKeyApprovalHook implements MailboxAuthorityHook {
    private static final Logger log = LoggerFactory.getLogger(JdbcKeyApprovalHook.class);

    private final JdbcTemplate jdbc;

    JdbcKeyApprovalHook(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public CloseResult close(long accountId, long userId) {
        int keys = 0;
        int approvals = 0;
        if (tableExists("agent_api_key")) {
            keys = jdbc.update("UPDATE agent_api_key SET status='REVOKED', revoked_at=CURRENT_TIMESTAMP, " +
                    "revoked_reason='mailbox permanently deleted' WHERE mailbox_type='ACCOUNT' " +
                    "AND mailbox_id=? AND status='ACTIVE'", accountId);
        }
        if (tableExists("agent_send_request")) {
            List<Long> pendingIds = tableExists("agent_send_attachment")
                    ? jdbc.queryForList("SELECT a.pending_attachment_id FROM agent_send_attachment a " +
                    "JOIN agent_send_request r ON r.request_id=a.request_id " +
                    "WHERE r.user_id=? AND r.mailbox_id=? AND r.status IN ('PENDING','APPROVED') " +
                    "AND a.pending_attachment_id IS NOT NULL", Long.class, userId, accountId)
                    : List.of();
            approvals = jdbc.update("UPDATE agent_send_request SET status='CANCELLED', " +
                    "cancel_reason='mailbox permanently deleted', cancelled_at=CURRENT_TIMESTAMP, " +
                    "updated_at=CURRENT_TIMESTAMP, version=version+1 " +
                    "WHERE user_id=? AND mailbox_id=? AND status IN ('PENDING','APPROVED')", userId, accountId);
            if (approvals > 0) discardPending(pendingIds, userId);
        }
        return new CloseResult(keys, approvals);
    }

    private void discardPending(List<Long> pendingIds, long userId) {
        for (Long pendingId : pendingIds) {
            try {
                var rows = jdbc.query("SELECT storage_path FROM pending_attachment " +
                        "WHERE id=? AND uploader_id=? AND status='UPLOADED'",
                        (rs, row) -> rs.getString(1), pendingId, userId);
                for (String stored : rows) {
                    try {
                        Files.deleteIfExists(Path.of(stored));
                    } catch (Exception ex) {
                        log.warn("审批待绑定附件文件删除失败: {}", stored, ex);
                    }
                }
                jdbc.update("DELETE FROM pending_attachment WHERE id=? AND uploader_id=? AND status='UPLOADED'",
                        pendingId, userId);
            } catch (RuntimeException ex) {
                log.warn("审批待绑定附件清理失败: {}", pendingId, ex);
            }
        }
    }

    private boolean tableExists(String table) {
        try (var connection = jdbc.getDataSource().getConnection()) {
            var metadata = connection.getMetaData();
            for (String candidate : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
                try (var tables = metadata.getTables(connection.getCatalog(), null, candidate,
                        new String[]{"TABLE"})) {
                    if (tables.next()) return true;
                }
            }
            return false;
        } catch (SQLException ex) {
            throw new IllegalStateException("无法检查授权表 " + table, ex);
        }
    }
}
