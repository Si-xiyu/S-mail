package com.smartmail.nativemail;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 原生邮箱生命周期与删除编排。
 *
 * <p>删除顺序按 Core 对接契约：确认完整地址 → 本地 DELETING 并关闭 Key/审批 → 调 Server DELETE
 * → 用旧 Server ID 确认 410 → 清理本地邮件/附件/映射。任一步失败都保持 DELETING，可用同一 ID 重试。
 */
@Service
public class NativeMailboxService {
    private static final Logger log = LoggerFactory.getLogger(NativeMailboxService.class);
    private static final Set<String> RESERVED = Set.of(
            "postmaster", "abuse", "admin", "root", "mailer-daemon", "no-reply", "noreply");

    private final NativeServerProperties properties;
    private final NativeServerClient client;
    private final NativeMailboxRepository mailboxes;
    private final NativeSubmissionRepository submissions;
    private final NativeMailboxGuard guard;
    private final List<MailboxAuthorityHook> authorityHooks;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    NativeMailboxService(NativeServerProperties properties, NativeServerClient client,
                         NativeMailboxRepository mailboxes, NativeSubmissionRepository submissions,
                         NativeMailboxGuard guard, List<MailboxAuthorityHook> authorityHooks,
                         TransactionTemplate transactions, ObjectMapper json) {
        this.properties = properties;
        this.client = client;
        this.mailboxes = mailboxes;
        this.submissions = submissions;
        this.guard = guard;
        this.authorityHooks = authorityHooks == null ? List.of() : authorityHooks;
        this.transactions = transactions;
        this.json = json;
    }

    // ------------------------------------------------------------------ lifecycle

    public List<MailboxView> list() {
        long user = UserContext.requireUserId();
        return mailboxes.listByUser(user).stream()
                .map(row -> MailboxView.from(row, properties.getDomain())).toList();
    }

    public MailboxView get(long id) {
        var row = requireOwned(id);
        if (row.deleted()) throw new BusinessException(410, "原生邮箱已永久删除");
        return MailboxView.from(row, properties.getDomain());
    }

    public MailboxView create(String localPart, String displayName) {
        long user = UserContext.requireUserId();
        configure();
        String local = normalizeLocalPart(localPart);
        String address = local + "@" + properties.getDomain();
        String display = normalizeDisplayName(displayName);

        var inUse = mailboxes.findByActiveAddress(address);
        long accountId;
        NativeMailboxRepository.Row row;
        boolean resumed = false;
        if (inUse.isPresent()) {
            var existing = inUse.get();
            if (existing.userId() == user && "PENDING".equals(existing.status())) {
                // 上一次创建超时或中断：复用同一本地占位行，按地址查询后接管已创建的 Server 邮箱。
                accountId = existing.id();
                row = existing;
                resumed = true;
            } else {
                throw new BusinessException(409, "该地址已被占用，请更换地址前缀");
            }
        } else {
            try {
                long createdId = transactions.execute(status -> {
                    long id = mailboxes.insertAccount(user, address);
                    mailboxes.insertPending(id, user, address, local, display);
                    return id;
                });
                accountId = createdId;
            } catch (NativeMailboxRepository.NativeConflictException | org.springframework.dao.DuplicateKeyException ex) {
                throw new BusinessException(409, "该地址已被占用，请更换地址前缀");
            } catch (RuntimeException ex) {
                log.error("原生邮箱本地占位创建失败", ex);
                throw new BusinessException(503, "原生邮箱创建未完成，请稍后重试");
            }
            row = mailboxes.findById(accountId).orElseThrow(() ->
                    new BusinessException(503, "原生邮箱创建未完成，请稍后重试"));
        }

        NativeServerClient.Mailbox created;
        try {
            created = client.createMailbox(local, display);
        } catch (NativeServerException ex) {
            return handleCreateFailure(row, local, display, address, ex, resumed);
        }
        if (created == null || created.id() == null || created.address() == null
                || !address.equalsIgnoreCase(created.address())) {
            compensateServerMailbox(created);
            mailboxes.deletePendingRow(row.id());
            throw new BusinessException(503, "原生邮箱服务返回的地址与配置不一致，请检查域名配置");
        }
        try {
            if (mailboxes.markActive(row.id(), created.id(), created.generation(), display) == 0) {
                compensateServerMailbox(created);
                throw new BusinessException(409, "邮箱状态已变化，请刷新后重试");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            compensateServerMailbox(created);
            throw new BusinessException(503, "原生邮箱创建未完成，请稍后重试");
        }
        return MailboxView.from(mailboxes.findById(row.id()).orElseThrow(), properties.getDomain());
    }

    private MailboxView handleCreateFailure(NativeMailboxRepository.Row row, String local, String display,
                                            String address, NativeServerException ex, boolean resumed) {
        if (ex.hasStatus(400)) {
            mailboxes.deletePendingRow(row.id());
            throw new BusinessException(400, "地址前缀不合法或为保留地址，请更换");
        }
        if (ex.hasStatus(401) || ex.hasStatus(403)) {
            mailboxes.deletePendingRow(row.id());
            log.error("原生邮箱服务认证失败，请检查 SMARTMAIL_NATIVE_SERVER_TOKEN");
            throw new BusinessException(503, "原生邮箱服务认证失败，请联系管理员");
        }
        if (ex.hasStatus(409)) {
            // 只有“复用上次遗留 PENDING 行”的请求才允许按地址接管；全新请求遇到 409
            // 说明地址已被其他身份占用，不能借 Server 无法返回 owner 的查询接管。
            if (!resumed) {
                mailboxes.deletePendingRow(row.id());
                throw new BusinessException(409, "该地址已被占用，请更换地址前缀");
            }
            NativeServerClient.Mailbox existing;
            try {
                existing = client.findMailboxByAddress(address);
            } catch (NativeServerException lookup) {
                throw new BusinessException(503, "原生邮箱创建结果未确认，请稍后用相同地址重试");
            }
            if (existing == null) {
                mailboxes.deletePendingRow(row.id());
                throw new BusinessException(409, "该地址已被占用，请更换地址前缀");
            }
            if (!address.equalsIgnoreCase(existing.address())) {
                mailboxes.deletePendingRow(row.id());
                throw new BusinessException(409, "该地址已被占用，请更换地址前缀");
            }
            if (mailboxes.markActive(row.id(), existing.id(), existing.generation(), display) == 0) {
                throw new BusinessException(409, "邮箱状态已变化，请刷新后重试");
            }
            return MailboxView.from(mailboxes.findById(row.id()).orElseThrow(), properties.getDomain());
        }
        // 超时、5xx 或连接失败：保留 PENDING 行，按地址查询仍失败的靠用户用同一地址重试。
        throw new BusinessException(503, "原生邮箱创建结果未确认，请稍后用相同地址重试");
    }

    public DeleteView delete(long id, String confirmAddress) {
        long user = UserContext.requireUserId();
        var row = requireOwned(id);
        if (confirmAddress == null || confirmAddress.isBlank()) {
            throw new BusinessException(400, "请输入完整邮箱地址以确认删除");
        }
        if (!row.address().equalsIgnoreCase(confirmAddress.trim())) {
            throw new BusinessException(400, "确认地址与邮箱地址不一致，邮箱未删除");
        }
        if (row.deleted()) {
            return DeleteView.from(row, true);
        }

        // 0. 只读预检 Server 侧地址，发现漂移时在关闭授权前返回 400，保持本地状态不变。
        preflightServerAddress(row);

        // 1. 每次都幂等执行：标记 DELETING、隐藏条目、取消未完成 submission。
        //    即使上次在 hideItems/cancel 前中断，重试也会重新执行，保持失败关闭。
        mailboxes.markDeleting(id);
        mailboxes.hideItems(id);
        submissions.cancelForMailbox(id);

        // 2. 撤销 Key、取消待审批（幂等；失败则保留 DELETING 等待重试）。
        try {
            for (MailboxAuthorityHook hook : authorityHooks) {
                var closed = hook.close(id, user);
                if (closed != null) {
                    mailboxes.addClosed(id, closed.revokedKeys(), closed.cancelledApprovals());
                }
            }
        } catch (RuntimeException ex) {
            log.error("原生邮箱 {} 的 Key/审批失效失败，保留 DELETING 等待重试", id, ex);
            throw new BusinessException(503, "邮箱授权关闭失败，删除未完成，请重试");
        }

        // 3. 定位 Server 内部 ID。PENDING 行可能已在服务端创建成功，按地址查询后接管。
        String serverId = row.serverMailboxId();
        if (serverId == null && properties.isConfigured()) {
            try {
                var found = client.findMailboxByAddress(row.address());
                if (found != null) {
                    serverId = found.id();
                    mailboxes.setServerMailboxId(id, serverId, found.generation());
                }
            } catch (NativeServerException ex) {
                throw new BusinessException(503, "无法确认服务端邮箱状态，删除未完成，请重试");
            }
        }

        if (serverId != null) {
            deleteOnServer(serverId, confirmAddress.trim());
            verifyDeletedOnServer(serverId);
        }

        // 4. 锁定账号行后重新枚举并清理，避免与正在提交的同步/并发删除交错。
        java.util.concurrent.atomic.AtomicBoolean alreadyDeleted = new java.util.concurrent.atomic.AtomicBoolean(false);
        try {
            transactions.executeWithoutResult(status -> {
                mailboxes.lockAccount(id);
                String currentStatus = mailboxes.lockRow(id);
                if ("DELETED".equals(currentStatus)) {
                    alreadyDeleted.set(true);
                    return;
                }
                List<Long> mailIds = mailboxes.listMailIds(id);
                for (String stored : mailboxes.listAttachmentPaths(mailIds)) {
                    try {
                        Files.deleteIfExists(Path.of(stored));
                    } catch (IOException ex) {
                        throw new BusinessException(503, "附件清理未完成，请重试删除");
                    }
                }
                mailboxes.deleteMailData(id, mailIds);
                mailboxes.markDeleted(id, mailIds.size());
                mailboxes.deleteAccountAndRow(id);
            });
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("原生邮箱 {} 的本地清理失败，保留 DELETING 等待重试", id, ex);
            throw new BusinessException(503, "本地清理未完成，请重试删除");
        }
        return DeleteView.from(mailboxes.findById(id).orElseThrow(), alreadyDeleted.get());
    }

    /** Server 地址与本地不一致时提前失败；404/410/409 交给删除流程处理。 */
    private void preflightServerAddress(NativeMailboxRepository.Row row) {
        if (row.serverMailboxId() == null || !properties.isConfigured()) return;
        try {
            var server = client.getMailbox(row.serverMailboxId());
            if (server != null && !"DELETED".equals(server.status())
                    && !row.address().equalsIgnoreCase(server.address())) {
                throw new BusinessException(400, "服务端邮箱地址与本地记录不一致，请重新输入或联系管理员");
            }
        } catch (NativeServerException ex) {
            if (ex.hasStatus(404) || ex.hasStatus(410) || ex.hasStatus(409)) return;
            throw new BusinessException(503, "无法确认服务端邮箱状态，删除未开始，请重试");
        }
    }

    private void deleteOnServer(String serverId, String confirmAddress) {
        try {
            var result = client.deleteMailbox(serverId, confirmAddress);
            if (result == null || !"DELETED".equals(result.status())) {
                throw new BusinessException(503, "邮箱删除未完成，请重试");
            }
        } catch (NativeServerException ex) {
            if (ex.hasStatus(404) || ex.hasStatus(410)) {
                return; // 服务端已不存在/已删除，继续本地清理。
            }
            if (ex.hasStatus(400)) {
                throw new BusinessException(409, "服务端确认地址不一致，邮箱仍不可用，请联系管理员");
            }
            throw new BusinessException(503, "邮箱删除未完成，请重试");
        }
    }

    private void verifyDeletedOnServer(String serverId) {
        try {
            var current = client.getMailbox(serverId);
            if (current != null && "DELETED".equals(current.status())) return;
            throw new BusinessException(503, "邮箱删除未完成，请重试");
        } catch (NativeServerException ex) {
            if (ex.hasStatus(410) || ex.hasStatus(404)) return;
            throw new BusinessException(503, "邮箱删除未完成，请重试");
        }
    }

    private void compensateServerMailbox(NativeServerClient.Mailbox created) {
        if (created == null || created.id() == null) return;
        try {
            client.deleteMailbox(created.id(), created.address());
        } catch (RuntimeException ex) {
            log.error("无法回滚已创建的原生邮箱 {}", created.id(), ex);
        }
    }

    // ------------------------------------------------------------------ delivery

    public DeliveryView delivery(long mailboxId, long mailId) {
        var mailbox = requireOwned(mailboxId);
        if (mailbox.deleted()) throw new BusinessException(410, "原生邮箱已永久删除");
        if (!mailbox.active()) throw new BusinessException(409, "原生邮箱正在删除，无法查询投递状态");
        var local = submissions.byMail(mailboxId, mailId)
                .orElseThrow(() -> new BusinessException(404, "该邮件没有原生邮箱投递记录"));
        if (mailbox.serverMailboxId() == null || local.serverSubmissionId() == null) {
            return DeliveryView.from(local, json);
        }
        try {
            var remote = client.getSubmission(mailbox.serverMailboxId(), local.serverSubmissionId());
            if (remote != null) {
                submissions.refresh(local, remote);
                return DeliveryView.from(remote);
            }
        } catch (NativeServerException ex) {
            log.debug("查询原生邮箱投递状态失败，返回本地记录: {}", ex.getCode());
        }
        return DeliveryView.from(local, json);
    }

    // ------------------------------------------------------------------ helpers

    public Optional<NativeMailboxRepository.Row> findActiveByAccount(long accountId) {
        return mailboxes.findByAccountId(accountId).filter(NativeMailboxRepository.Row::active);
    }

    public NativeMailboxRepository.Row requireActiveAccount(long accountId) {
        var nativeRow = guard.requireActiveIfNative(accountId);
        return nativeRow.orElseThrow(() -> new BusinessException(400, "不是原生邮箱"));
    }

    public NativeServerProperties properties() {
        return properties;
    }

    public NativeServerClient client() {
        return client;
    }

    private NativeMailboxRepository.Row requireOwned(long id) {
        long user = UserContext.requireUserId();
        return mailboxes.findById(id)
                .filter(row -> row.userId() == user)
                .orElseThrow(() -> new BusinessException(404, "原生邮箱不存在"));
    }

    private void configure() {
        try {
            client.requireConfigured();
        } catch (NativeServerException ex) {
            throw new BusinessException(503, "原生邮箱服务尚未配置，请联系管理员");
        }
    }

    private String normalizeLocalPart(String localPart) {
        if (localPart == null) throw new BusinessException(400, "请输入邮箱地址前缀");
        String local = localPart.trim().toLowerCase(Locale.ROOT);
        if (properties.getDomain().isBlank()) {
            throw new BusinessException(503, "原生邮箱域名尚未配置");
        }
        if (local.length() < 1 || local.length() > 64) {
            throw new BusinessException(400, "地址前缀长度需为 1-64 个字符");
        }
        if (!local.matches("[a-z0-9](?:[a-z0-9._-]*[a-z0-9])?")) {
            throw new BusinessException(400, "地址前缀只能包含小写字母、数字、点、下划线和中划线，且首尾为字母或数字");
        }
        if (local.contains("..")) {
            throw new BusinessException(400, "地址前缀不能包含连续的点");
        }
        if (RESERVED.contains(local)) {
            throw new BusinessException(400, "该地址前缀为保留字");
        }
        return local;
    }

    private String normalizeDisplayName(String displayName) {
        if (displayName == null) return null;
        String value = displayName.replaceAll("[\\r\\n]", " ").trim();
        return value.isEmpty() ? null : value.substring(0, Math.min(value.length(), 128));
    }

    // ------------------------------------------------------------------ views

    public record MailboxView(long id, long accountId, String address, String localPart, String displayName,
                              String domain, int generation, String status, LocalDateTime createdAt,
                              LocalDateTime deletedAt) {
        static MailboxView from(NativeMailboxRepository.Row row, String domain) {
            return new MailboxView(row.id(), row.id(), row.address(), row.localPart(), row.displayName(),
                    domain, row.serverGeneration(), row.status(), row.createdAt(), row.deletedAt());
        }
    }

    public record DeleteView(long id, String address, String status, boolean alreadyDeleted,
                             int revokedKeyCount, int cancelledApprovalCount, int purgedMailCount,
                             LocalDateTime deletedAt) {
        static DeleteView from(NativeMailboxRepository.Row row, boolean alreadyDeleted) {
            return new DeleteView(row.id(), row.address(), row.status(), alreadyDeleted,
                    row.closedKeys(), row.closedApprovals(), row.purgedMails(), row.deletedAt());
        }
    }

    public record DeliveryView(String submissionId, String mailboxId, String status, List<String> recipients,
                               List<NativeServerClient.RecipientResult> recipientResults, int attempts,
                               String lastError, String rfcMessageId, String submittedAt,
                               String updatedAt, String deliveredAt) {
        static DeliveryView from(NativeServerClient.Submission submission) {
            return new DeliveryView(submission.submissionId(), submission.mailboxId(), submission.status(),
                    submission.recipients(), submission.recipientResults(), submission.attempts(),
                    submission.lastError(), submission.rfcMessageId(), submission.submittedAt(),
                    submission.updatedAt(), submission.deliveredAt());
        }

        static DeliveryView from(NativeSubmissionRepository.Row row, ObjectMapper json) {
            List<String> recipients = List.of();
            List<NativeServerClient.RecipientResult> results = List.of();
            try {
                if (row.recipients() != null) {
                    recipients = json.readValue(row.recipients(), new TypeReference<List<String>>() { });
                }
                if (row.recipientResults() != null) {
                    results = json.readValue(row.recipientResults(),
                            new TypeReference<List<NativeServerClient.RecipientResult>>() { });
                }
            } catch (Exception ignored) {
                // 本地记录损坏时返回状态与错误，不阻断查询。
            }
            return new DeliveryView(row.serverSubmissionId(), String.valueOf(row.mailboxId()), row.status(),
                    recipients, results, 0, row.lastError(), row.rfcMessageId(),
                    row.submittedAt() == null ? null : row.submittedAt().toString(),
                    row.updatedAt() == null ? null : row.updatedAt().toString(), null);
        }
    }
}
