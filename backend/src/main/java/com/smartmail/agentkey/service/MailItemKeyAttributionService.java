package com.smartmail.agentkey.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agent.entity.AgentSendRequest;
import com.smartmail.agent.mapper.AgentSendRequestMapper;
import com.smartmail.agentkey.dto.MailItemKeyAttributionResponse;
import com.smartmail.agentkey.entity.AgentAccessAudit;
import com.smartmail.agentkey.entity.AgentApiKey;
import com.smartmail.agentkey.mapper.AgentAccessAuditMapper;
import com.smartmail.agentkey.mapper.AgentApiKeyMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 汇总一封具体邮件的真实外部 Key 使用记录，供工作台邮件头部展示。
 *
 * <p>读取归因只取 {@code agent_access_audit} 的 READ_DETAIL/ALLOW 行，resource 已由
 * 读取服务精确写成 {@code mailbox:<type>:<id>/item:<itemId>}；拒绝事件已在通知中展示，
 * 不进入详情归因。发信归因只取 {@code agent_send_request} 中 SUBMITTED 且在 Java 侧
 * 解析结果并核对 mailId 完全相等的记录。两者都先按当前用户和邮箱归属过滤，因此不会
 * 跨账号，也不会因邮箱只有一把 Key 就猜测归因。</p>
 */
@Service
public class MailItemKeyAttributionService {

    private static final int MAX_ENTRIES = 20;
    private static final int SEND_SCAN_BATCH = 50;
    private static final int SEND_SCAN_MAX_ROWS = 1000;
    private static final String OPERATION_READ_DETAIL = "READ_DETAIL";
    private static final String OPERATION_SEND = "SEND";

    private final MailboxItemMapper mailboxItems;
    private final AgentAccessAuditMapper audits;
    private final AgentSendRequestMapper sends;
    private final AgentApiKeyMapper keys;
    private final ObjectMapper json;

    public MailItemKeyAttributionService(MailboxItemMapper mailboxItems,
                                         AgentAccessAuditMapper audits,
                                         AgentSendRequestMapper sends,
                                         AgentApiKeyMapper keys,
                                         ObjectMapper json) {
        this.mailboxItems = mailboxItems;
        this.audits = audits;
        this.sends = sends;
        this.keys = keys;
        this.json = json;
    }

    public MailItemKeyAttributionResponse forItem(Long itemId) {
        Long userId = UserContext.requireUserId();
        MailboxItem item = mailboxItems.selectById(itemId);
        if (item == null || !userId.equals(item.getUserId()) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮箱条目不存在");
        }
        if (item.getAccountId() == null) {
            return new MailItemKeyAttributionResponse(itemId, null, List.of());
        }

        Long accountId = item.getAccountId();
        String accountResource = "mailbox:" + MailboxRef.ACCOUNT + ":" + accountId + "/item:" + itemId;
        String nativeResource = "mailbox:" + MailboxRef.NATIVE + ":" + accountId + "/item:" + itemId;

        List<MailItemKeyAttributionResponse.Attribution> entries = new ArrayList<>();
        for (AgentAccessAudit audit : audits.listItemDetailAudits(
                userId, accountId, accountResource, nativeResource, MAX_ENTRIES)) {
            entries.add(readAttribution(audit));
        }
        if ("SENT".equalsIgnoreCase(item.getFolder()) && item.getMailId() != null) {
            entries.addAll(scanSendAttributions(userId, accountId, item.getMailId()));
        }

        entries.sort((left, right) -> compareNewestFirst(left.occurredAt(), right.occurredAt()));
        if (entries.size() > MAX_ENTRIES) {
            entries = new ArrayList<>(entries.subList(0, MAX_ENTRIES));
        }
        return new MailItemKeyAttributionResponse(itemId, accountId, List.copyOf(entries));
    }

    /**
     * 有界分批扫描，直到收集够真实命中、记录用完或达到扫描上限。分批读取而不是先 LIKE
     * 再 LIMIT，避免 11 与 110 这类同前缀 mailId 把真正的命中挤出首批结果。
     */
    private List<MailItemKeyAttributionResponse.Attribution> scanSendAttributions(
            Long userId, Long accountId, Long mailId) {
        List<MailItemKeyAttributionResponse.Attribution> found = new ArrayList<>();
        long offset = 0;
        int scanned = 0;
        while (found.size() < MAX_ENTRIES && scanned < SEND_SCAN_MAX_ROWS) {
            List<AgentSendRequest> batch = sends.scanSubmittedForMail(
                    userId, accountId, SEND_SCAN_BATCH, offset);
            if (batch.isEmpty()) {
                break;
            }
            scanned += batch.size();
            for (AgentSendRequest row : batch) {
                if (mailId.equals(submittedMailId(row.getResultJson()))) {
                    found.add(sendAttribution(userId, row));
                    if (found.size() >= MAX_ENTRIES) {
                        break;
                    }
                }
            }
            if (batch.size() < SEND_SCAN_BATCH) {
                break;
            }
            offset += batch.size();
        }
        return found;
    }

    private MailItemKeyAttributionResponse.Attribution readAttribution(AgentAccessAudit audit) {
        String prefix = null;
        String principal = audit.getPrincipal();
        if (principal != null && principal.startsWith("key:")) {
            String rest = principal.substring("key:".length());
            int slash = rest.indexOf('/');
            prefix = slash >= 0 ? rest.substring(0, slash) : rest;
        }
        return new MailItemKeyAttributionResponse.Attribution(
                OPERATION_READ_DETAIL,
                maskKey(prefix),
                audit.getCreatedAt()
        );
    }

    private MailItemKeyAttributionResponse.Attribution sendAttribution(Long userId, AgentSendRequest row) {
        AgentApiKey key = findKey(row.getKeyId());
        String prefix = key != null && userId.equals(key.getUserId()) ? key.getKeyPrefix() : null;
        LocalDateTime occurredAt = row.getSubmittedAt() != null
                ? row.getSubmittedAt()
                : (row.getCompletedAt() != null ? row.getCompletedAt() : row.getCreatedAt());
        return new MailItemKeyAttributionResponse.Attribution(
                OPERATION_SEND,
                maskKey(prefix),
                occurredAt
        );
    }

    private AgentApiKey findKey(String rawKeyId) {
        if (rawKeyId == null || rawKeyId.isBlank()) {
            return null;
        }
        try {
            return keys.selectById(Long.valueOf(rawKeyId.trim()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Long submittedMailId(String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = json.readTree(resultJson);
            JsonNode mailId = node == null ? null : node.get("mailId");
            return mailId != null && mailId.isIntegralNumber() ? mailId.asLong() : null;
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 只保留 Key 前缀的开头，末尾统一替换为省略号。即使传入完整 Key，也不会回显全文。
     */
    private String maskKey(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return null;
        }
        String value = prefix.trim();
        int keep = Math.min(8, value.length() - 1);
        if (keep < 1) {
            return "...";
        }
        return value.substring(0, keep) + "...";
    }

    private int compareNewestFirst(LocalDateTime left, LocalDateTime right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        return right.compareTo(left);
    }
}
