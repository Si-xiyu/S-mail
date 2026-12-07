package com.smartmail.agent.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agent.dto.AgentApprovalDetail;
import com.smartmail.agent.dto.AgentApprovalSummary;
import com.smartmail.agent.dto.AgentRecipients;
import com.smartmail.agent.entity.AgentSendAttachment;
import com.smartmail.agent.entity.AgentSendRequest;
import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.AgentKeyService;
import com.smartmail.agent.key.SendPolicy;
import com.smartmail.agent.mapper.AgentSendAttachmentMapper;
import com.smartmail.agent.mapper.AgentSendRequestMapper;
import com.smartmail.agent.send.AgentSendService;
import com.smartmail.agent.send.AgentSubmission;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.PageResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * A04.2：待审批请求的工作台读写与执行状态机。
 *
 * <p>所有状态迁移都通过带当前状态条件的 UPDATE 完成，并在实际提交前把请求认领为
 * SUBMITTING。批准、重试都会重新读取 Key 与绑定邮箱，不信任请求里的权限快照。</p>
 */
@Service
public class AgentApprovalService {

    private static final int MAX_PAGE_SIZE = 100;

    private final AgentSendRequestMapper requests;
    private final AgentSendAttachmentMapper attachmentRows;
    private final AgentKeyService keys;
    private final AgentSendService sends;
    private final AttachmentService attachmentService;
    private final ObjectMapper json;
    private final long submittingTimeoutSeconds;

    public AgentApprovalService(AgentSendRequestMapper requests, AgentSendAttachmentMapper attachmentRows,
                                AgentKeyService keys, AgentSendService sends,
                                AttachmentService attachmentService, ObjectMapper json,
                                @Value("${smartmail.agent-approval.submitting-timeout-seconds:600}")
                                long submittingTimeoutSeconds) {
        this.requests = requests;
        this.attachmentRows = attachmentRows;
        this.keys = keys;
        this.sends = sends;
        this.attachmentService = attachmentService;
        this.json = json;
        this.submittingTimeoutSeconds = submittingTimeoutSeconds;
    }

    public PageResponse<AgentApprovalSummary> list(long userId, Long mailboxId, String status,
                                                   int page, int pageSize) {
        String filter;
        try {
            filter = ApprovalStatus.requireListFilter(status);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(400, ex.getMessage());
        }
        int size = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        long currentPage = Math.max(1, page);
        long offset = (currentPage - 1) * size;
        List<AgentApprovalSummary> records = requests.listByUser(
                        userId, mailboxId, filter, SendPolicy.APPROVAL_REQUIRED.name(), size, offset)
                .stream().map(this::summary).toList();
        long total = requests.countByUser(userId, mailboxId, filter, SendPolicy.APPROVAL_REQUIRED.name());
        return new PageResponse<>(records, total, currentPage, size);
    }

    public AgentApprovalDetail detail(long userId, String requestId) {
        return detail(requireOwned(userId, requestId));
    }

    /**
     * 批准并执行。重复调用会返回当前状态；只有成功把 APPROVED 认领为 SUBMITTING 的
     * 那一次会真正提交。
     */
    public AgentApprovalDetail approve(long userId, String requestId) {
        AgentSendRequest row = requireApproval(userId, requestId);
        if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
            if (!recoverStaleSubmitting(row)) {
                return detail(row);
            }
            row = requireApproval(userId, requestId);
            if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
                return detail(row);
            }
        }
        if (ApprovalStatus.SUBMITTED.equals(row.getStatus())) {
            return detail(row);
        }
        if (ApprovalStatus.REJECTED.equals(row.getStatus()) || ApprovalStatus.CANCELLED.equals(row.getStatus())) {
            throw new BusinessException(409, "该审批请求已拒绝或取消，不能再次批准");
        }
        if (ApprovalStatus.FAILED.equals(row.getStatus()) || ApprovalStatus.UNKNOWN.equals(row.getStatus())) {
            throw new BusinessException(409, "该审批请求上次提交未完成，请使用重试接口");
        }
        if (ApprovalStatus.PENDING.equals(row.getStatus())) {
            requests.markApprovedIfPending(row.getRequestId(), userId, LocalDateTime.now());
            row = requireApproval(userId, requestId);
            if (ApprovalStatus.REJECTED.equals(row.getStatus()) || ApprovalStatus.CANCELLED.equals(row.getStatus())) {
                throw new BusinessException(409, "该审批请求已拒绝或取消，不能再次批准");
            }
            if (ApprovalStatus.SUBMITTING.equals(row.getStatus()) || ApprovalStatus.SUBMITTED.equals(row.getStatus())) {
                return detail(row);
            }
            if (!ApprovalStatus.APPROVED.equals(row.getStatus())) {
                throw new BusinessException(409, "审批请求状态已变化，请刷新后重试");
            }
        }
        if (!ApprovalStatus.APPROVED.equals(row.getStatus())) {
            return detail(row);
        }
        return execute(row);
    }

    /**
     * 拒绝只接受 PENDING。重复拒绝返回当前状态；已批准、提交中或已提交都不能再拒绝。
     */
    public AgentApprovalDetail reject(long userId, String requestId, String reason) {
        AgentSendRequest row = requireApproval(userId, requestId);
        if (ApprovalStatus.REJECTED.equals(row.getStatus())) {
            return detail(row);
        }
        if (!ApprovalStatus.PENDING.equals(row.getStatus())) {
            throw new BusinessException(409, "只有待审批的请求可以拒绝");
        }
        String storedReason = hasText(reason) ? reason.trim() : "用户拒绝";
        int changed = requests.markRejectedIfPending(requestId, userId, storedReason, LocalDateTime.now());
        if (changed == 0) {
            throw new BusinessException(409, "审批请求状态已变化，不能拒绝");
        }
        row = requireOwned(userId, requestId);
        discardAttachments(row);
        return detail(row);
    }

    /**
     * 失败重试。UNKNOWN 表示上次提交可能已经到达上游，必须显式确认后才允许再次提交。
     */
    public AgentApprovalDetail retry(long userId, String requestId, boolean confirmResubmit) {
        AgentSendRequest row = requireApproval(userId, requestId);
        if (ApprovalStatus.SUBMITTED.equals(row.getStatus())) {
            return detail(row);
        }
        if (ApprovalStatus.PENDING.equals(row.getStatus())) {
            throw new BusinessException(409, "待审批请求需要先批准，不能直接重试");
        }
        if (ApprovalStatus.APPROVED.equals(row.getStatus())) {
            throw new BusinessException(409, "请求已批准，请调用批准接口执行");
        }
        if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
            if (!recoverStaleSubmitting(row)) {
                throw new BusinessException(409, "请求正在提交中，请稍后刷新");
            }
            row = requireApproval(userId, requestId);
            if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
                throw new BusinessException(409, "请求正在提交中，请稍后刷新");
            }
        }
        if (ApprovalStatus.REJECTED.equals(row.getStatus()) || ApprovalStatus.CANCELLED.equals(row.getStatus())) {
            throw new BusinessException(409, "已拒绝或取消的请求不能重试");
        }
        if (!ApprovalStatus.FAILED.equals(row.getStatus()) && !ApprovalStatus.UNKNOWN.equals(row.getStatus())) {
            throw new BusinessException(409, "当前状态不允许重试");
        }
        if (ApprovalStatus.UNKNOWN.equals(row.getStatus()) && !confirmResubmit) {
            throw new BusinessException(409, "上次提交结果未知，确认检查发件箱且不再重复投递后再重试");
        }

        requireValidKey(row);
        String expected = row.getStatus();
        int claimed = requests.claimForSubmission(requestId, userId, expected,
                row.getVersion() == null ? 0L : row.getVersion(), LocalDateTime.now());
        if (claimed == 0) {
            return detail(requireOwned(userId, requestId));
        }
        row = requireOwned(userId, requestId);
        AgentKeyPrincipal afterClaim = requireValidKeyOrCancelSubmitting(row);
        if (afterClaim == null) {
            throw executionWasCancelled(userId, requestId);
        }
        sends.submitApproved(afterClaim, row);
        return detail(requireOwned(userId, requestId));
    }

    /**
     * 用户主动关闭一条审批。PENDING/APPROVED 以及 FAILED/UNKNOWN 都可取消；
     * SUBMITTING 只有在超时后才能转为 UNKNOWN 再取消，已提交请求不可取消。
     */
    public AgentApprovalDetail cancel(long userId, String requestId, String reason) {
        AgentSendRequest row = requireApproval(userId, requestId);
        if (ApprovalStatus.CANCELLED.equals(row.getStatus())) {
            return detail(row);
        }
        if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
            if (!recoverStaleSubmitting(row)) {
                throw new BusinessException(409, "请求正在提交中，不能取消");
            }
            row = requireOwned(userId, requestId);
        }
        String stored = hasText(reason) ? reason.trim() : "用户取消";
        LocalDateTime now = LocalDateTime.now();
        int changed = switch (row.getStatus()) {
            case ApprovalStatus.PENDING, ApprovalStatus.APPROVED ->
                    requests.cancelIfUnexecuted(requestId, userId, stored, now);
            case ApprovalStatus.FAILED, ApprovalStatus.UNKNOWN ->
                    requests.cancelIfRetryable(requestId, userId, stored, now);
            default -> 0;
        };
        if (changed == 0) {
            throw new BusinessException(409, "当前状态不能取消");
        }
        AgentSendRequest cancelled = requireOwned(userId, requestId);
        discardAttachments(cancelled);
        return detail(cancelled);
    }

    /**
     * 删除邮箱或撤销 Key 时取消未执行审批（PENDING / APPROVED），返回实际取消数量。
     * SUBMITTING 及更晚状态不会被误取消。
     */
    public int cancelByMailbox(long userId, long mailboxId, String reason) {
        String stored = hasText(reason) ? reason.trim() : "邮箱删除或停用，取消未执行审批";
        int cancelled = requests.cancelByMailbox(userId, mailboxId, stored, LocalDateTime.now());
        if (cancelled > 0) {
            requests.listByUser(userId, mailboxId, ApprovalStatus.CANCELLED, null, 10_000, 0)
                    .forEach(this::discardAttachments);
        }
        return cancelled;
    }

    public int cancelByKey(String keyId, String reason) {
        String stored = hasText(reason) ? reason.trim() : "Key 已撤销，取消未执行审批";
        int cancelled = requests.cancelByKey(keyId, stored, LocalDateTime.now());
        if (cancelled > 0) {
            requests.listByKeyAndStatus(keyId, ApprovalStatus.CANCELLED).forEach(this::discardAttachments);
        }
        return cancelled;
    }

    public AttachmentDownload downloadAttachment(long userId, String requestId, long attachmentId) {
        requireOwned(userId, requestId);
        AgentSendAttachment attachment = attachmentRows.selectById(attachmentId);
        if (attachment == null || !requestId.equals(attachment.getRequestId())) {
            throw new BusinessException(404, "审批附件不存在");
        }
        Path path = Path.of(attachment.getStoragePath());
        if (!Files.exists(path)) {
            throw new BusinessException(404, "审批附件文件不存在");
        }
        return new AttachmentDownload(new FileSystemResource(path),
                attachment.getMimeType() == null ? "application/octet-stream" : attachment.getMimeType(),
                attachment.getOriginalName());
    }

    private AgentApprovalDetail execute(AgentSendRequest row) {
        requireValidKey(row);
        int claimed = requests.claimForSubmission(row.getRequestId(), row.getUserId(),
                ApprovalStatus.APPROVED, row.getVersion() == null ? 0L : row.getVersion(), LocalDateTime.now());
        if (claimed == 0) {
            return detail(requireOwned(row.getUserId(), row.getRequestId()));
        }
        AgentSendRequest claimedRow = requireOwned(row.getUserId(), row.getRequestId());
        AgentKeyPrincipal afterClaim = requireValidKeyOrCancelSubmitting(claimedRow);
        if (afterClaim == null) {
            throw executionWasCancelled(row.getUserId(), row.getRequestId());
        }
        sends.submitApproved(afterClaim, claimedRow);
        return detail(requireOwned(row.getUserId(), row.getRequestId()));
    }

    private AgentKeyPrincipal requireValidKey(AgentSendRequest row) {
        Optional<AgentKeyPrincipal> found = keys.findRevalidated(row.getKeyId());
        if (found.isEmpty()) {
            cancelAndThrow(row, "Agent Key 已撤销或绑定邮箱已失效，审批已取消");
        }
        AgentKeyPrincipal principal = found.get();
        if (principal.sendPolicy() == SendPolicy.FORBIDDEN) {
            cancelAndThrow(row, "Agent Key 已被设置为禁止发信，审批已取消");
        }
        if (!principal.keyId().equals(row.getKeyId())
                || principal.userId() != row.getUserId()
                || principal.mailboxId() != row.getMailboxId()
                || !principal.mailboxKind().name().equals(row.getMailboxKind())
                || !principal.mailboxEmail().equalsIgnoreCase(row.getMailboxEmail())) {
            cancelAndThrow(row, "Agent Key 的绑定邮箱已变化，审批已取消");
        }
        return principal;
    }

    /** 认领为 SUBMITTING 后再次检查；返回 null 表示已经取消并应停止提交。 */
    private AgentKeyPrincipal requireValidKeyOrCancelSubmitting(AgentSendRequest row) {
        Optional<AgentKeyPrincipal> found = keys.findRevalidated(row.getKeyId());
        if (found.isEmpty() || found.get().sendPolicy() == SendPolicy.FORBIDDEN
                || !found.get().keyId().equals(row.getKeyId())
                || found.get().userId() != row.getUserId()
                || found.get().mailboxId() != row.getMailboxId()
                || !found.get().mailboxKind().name().equals(row.getMailboxKind())
                || !found.get().mailboxEmail().equalsIgnoreCase(row.getMailboxEmail())) {
            if (requests.cancelIfSubmitting(row.getRequestId(), row.getUserId(),
                    "执行前授权重查失败，已停止提交", LocalDateTime.now()) > 0) {
                discardAttachments(row);
            }
            return null;
        }
        return found.get();
    }

    private BusinessException executionWasCancelled(long userId, String requestId) {
        AgentSendRequest current = requireOwned(userId, requestId);
        if (ApprovalStatus.CANCELLED.equals(current.getStatus())) {
            return new BusinessException(409, "执行前授权重查失败，审批已取消");
        }
        return new BusinessException(409, "审批请求状态已变化，请刷新后重试");
    }

    private boolean recoverStaleSubmitting(AgentSendRequest row) {
        if (row.getSubmittingAt() == null || submittingTimeoutSeconds <= 0) {
            return false;
        }
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(submittingTimeoutSeconds);
        if (!row.getSubmittingAt().isBefore(cutoff)) {
            return false;
        }
        return requests.markStaleSubmittingUnknown(row.getRequestId(), row.getUserId(),
                "提交过程超时，结果未知，请检查发件箱后再决定是否重试",
                cutoff, LocalDateTime.now()) > 0;
    }

    private void cancelAndThrow(AgentSendRequest row, String reason) {
        LocalDateTime now = LocalDateTime.now();
        int changed = switch (row.getStatus()) {
            case ApprovalStatus.SUBMITTING -> requests.cancelIfSubmitting(row.getRequestId(), row.getUserId(), reason, now);
            case ApprovalStatus.FAILED, ApprovalStatus.UNKNOWN ->
                    requests.cancelIfRetryable(row.getRequestId(), row.getUserId(), reason, now);
            default -> requests.cancelIfUnexecuted(row.getRequestId(), row.getUserId(), reason, now);
        };
        if (changed > 0) {
            discardAttachments(row);
        }
        throw new BusinessException(409, reason);
    }

    private AgentSendRequest requireApproval(long userId, String requestId) {
        AgentSendRequest row = requireOwned(userId, requestId);
        if (!SendPolicy.APPROVAL_REQUIRED.name().equals(row.getSendPolicy())) {
            throw new BusinessException(409, "该请求不是逐封审批请求");
        }
        return row;
    }

    private AgentSendRequest requireOwned(long userId, String requestId) {
        AgentSendRequest row = requests.findByRequestIdAndUser(requestId, userId);
        if (row == null) {
            throw new BusinessException(404, "审批请求不存在");
        }
        return row;
    }

    private void discardAttachments(AgentSendRequest row) {
        for (AgentSendAttachment attachment : attachmentRows.listByRequestId(row.getRequestId())) {
            if (attachment.getPendingAttachmentId() != null) {
                attachmentService.discardPendingForUser(attachment.getPendingAttachmentId(), row.getUserId());
            }
        }
    }

    private AgentApprovalSummary summary(AgentSendRequest row) {
        return new AgentApprovalSummary(row.getRequestId(), row.getMailboxId(), row.getMailboxEmail(),
                row.getKeyId(), row.getSubject(), recipients(row), row.getStatus(),
                row.getAttachmentCount() == null ? 0 : row.getAttachmentCount(),
                row.getAttempts() == null ? 0 : row.getAttempts(),
                row.getCreatedAt(), row.getUpdatedAt(), row.getSubmittedAt());
    }

    private AgentApprovalDetail detail(AgentSendRequest row) {
        List<AgentApprovalDetail.Attachment> attachments = attachmentRows.listByRequestId(row.getRequestId()).stream()
                .map(attachment -> new AgentApprovalDetail.Attachment(
                        attachment.getId(), attachment.getOriginalName(), attachment.getMimeType(),
                        attachment.getFileSize(), attachment.getSha256(),
                        "/api/v1/agent/approvals/" + row.getRequestId() + "/attachments/" + attachment.getId()))
                .toList();
        return new AgentApprovalDetail(row.getRequestId(), row.getMailboxId(), row.getMailboxKind(),
                row.getMailboxEmail(), row.getKeyId(), row.getSendPolicy(), row.getStatus(), recipients(row),
                row.getSubject(), row.getContentText(), row.getContentHtml(), attachments, result(row),
                row.getErrorMessage(), row.getRejectReason(), row.getCancelReason(),
                row.getAttempts() == null ? 0 : row.getAttempts(),
                row.getCreatedAt(), row.getUpdatedAt(), row.getApprovedAt(), row.getRejectedAt(),
                row.getCancelledAt(), row.getSubmittingAt(), row.getSubmittedAt(), row.getCompletedAt());
    }

    private AgentRecipients recipients(AgentSendRequest row) {
        try {
            return json.readValue(row.getRecipientsJson(), AgentRecipients.class);
        } catch (Exception ex) {
            throw new IllegalStateException("审批请求的收件人记录无法读取", ex);
        }
    }

    private AgentSubmission result(AgentSendRequest row) {
        if (hasText(row.getResultJson()) && isResultStatus(row.getStatus())) {
            try {
                AgentSubmission parsed = json.readValue(row.getResultJson(), AgentSubmission.class);
                if (row.getStatus().equals(parsed.status())) {
                    return parsed;
                }
            } catch (Exception ignored) {
                // Fall through to a status-only result for old or partially written rows.
            }
        }
        if (ApprovalStatus.PENDING.equals(row.getStatus()) || ApprovalStatus.APPROVED.equals(row.getStatus())) {
            return null;
        }
        return AgentSubmission.statusOnly(row.getStatus(), row.getErrorMessage());
    }

    private boolean isResultStatus(String status) {
        return ApprovalStatus.SUBMITTED.equals(status) || ApprovalStatus.FAILED.equals(status)
                || ApprovalStatus.UNKNOWN.equals(status) || ApprovalStatus.REJECTED.equals(status)
                || ApprovalStatus.CANCELLED.equals(status);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record AttachmentDownload(Resource resource, String mimeType, String filename) {
    }
}
