package com.smartmail.agent.send;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agent.approval.ApprovalStatus;
import com.smartmail.agent.dto.AgentRecipients;
import com.smartmail.agent.dto.AgentSendAcceptResponse;
import com.smartmail.agent.dto.AgentSendMailRequest;
import com.smartmail.agent.entity.AgentSendAttachment;
import com.smartmail.agent.entity.AgentSendRequest;
import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.AgentKeyService;
import com.smartmail.agent.key.SendPolicy;
import com.smartmail.agent.mapper.AgentSendAttachmentMapper;
import com.smartmail.agent.mapper.AgentSendRequestMapper;
import com.smartmail.attachment.config.AttachmentStorageConfig;
import com.smartmail.attachment.entity.PendingAttachment;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.common.exception.BusinessException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import com.smartmail.nativemail.NativeMailboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A04.1：校验 Key 后按 FORBIDDEN / APPROVAL_REQUIRED / DIRECT 处理发信请求。
 * 发信身份取 Key 绑定邮箱，待审批请求会保存固定后的收件人、正文和附件摘要。
 */
@Service
public class AgentSendService {

    private final AgentKeyService keys;
    private final AgentMailboxGateway gateway;
    private final AgentSendRequestMapper requests;
    private final AgentSendAttachmentMapper attachmentRows;
    private final AttachmentService attachmentService;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final AttachmentStorageConfig storage;
    private final NativeMailboxRepository nativeMailboxes;
    private final long submittingTimeoutSeconds;
    private final long maxAttachmentTotalBytes;

    public AgentSendService(AgentKeyService keys, AgentMailboxGateway gateway,
                            AgentSendRequestMapper requests, AgentSendAttachmentMapper attachmentRows,
                            AttachmentService attachmentService, ObjectMapper json, TransactionTemplate tx,
                            AttachmentStorageConfig storage,
                            NativeMailboxRepository nativeMailboxes,
                            @Value("${smartmail.agent-approval.submitting-timeout-seconds:600}")
                            long submittingTimeoutSeconds,
                            @Value("${smartmail.agent-approval.max-attachment-total-bytes:20971520}")
                            long maxAttachmentTotalBytes) {
        this.keys = keys;
        this.gateway = gateway;
        this.requests = requests;
        this.attachmentRows = attachmentRows;
        this.attachmentService = attachmentService;
        this.json = json;
        this.tx = tx;
        this.storage = storage;
        this.nativeMailboxes = nativeMailboxes;
        this.submittingTimeoutSeconds = submittingTimeoutSeconds;
        this.maxAttachmentTotalBytes = maxAttachmentTotalBytes;
    }

    public AgentSendAcceptResponse send(String rawKey, AgentSendMailRequest request) {
        AgentKeyPrincipal principal = keys.authenticate(rawKey);
        if (principal.sendPolicy() == SendPolicy.FORBIDDEN) {
            throw new BusinessException(403, "该 Agent Key 禁止发信");
        }
        Normalized normalized = normalize(request);
        List<DecodedAttachment> decoded = decodeAttachments(request.attachments());
        String payloadHash = payloadHash(normalized, decoded, principal);

        if (hasText(request.clientRequestId())) {
            AgentSendRequest existing = requests.findByKeyAndClientRequestId(
                    principal.keyId(), principal.userId(), request.clientRequestId().trim());
            if (existing != null) {
                if (!payloadHash.equals(existing.getPayloadHash())) {
                    throw new BusinessException(409, "clientRequestId 已用于不同的发信内容");
                }
                if (principal.sendPolicy() == SendPolicy.DIRECT
                        && (ApprovalStatus.APPROVED.equals(existing.getStatus())
                        || ApprovalStatus.FAILED.equals(existing.getStatus()))) {
                    return executeDirect(principal, existing);
                }
                return responseFor(existing, "请求已存在，返回当前状态");
            }
        }

        String mailboxEmail = gateway.resolveEmail(principal);
        if (!mailboxEmail.equalsIgnoreCase(principal.mailboxEmail())) {
            throw new BusinessException(409, "Key 绑定邮箱与当前邮箱身份不一致，请重新签发或绑定 Key");
        }

        List<PendingAttachment> stored = new ArrayList<>();
        AgentSendRequest row = newRequest(principal, mailboxEmail, normalized, decoded, payloadHash, request);
        boolean direct = principal.sendPolicy() == SendPolicy.DIRECT;
        row.setStatus(direct ? ApprovalStatus.APPROVED : ApprovalStatus.PENDING);
        if (direct) {
            row.setApprovedAt(LocalDateTime.now());
        }
        try {
            for (DecodedAttachment file : decoded) {
                stored.add(attachmentService.storeForUser(
                        principal.userId(), file.name(), file.mimeType(), file.content()));
            }
            persist(row, stored);
        } catch (DataIntegrityViolationException ex) {
            for (PendingAttachment pending : stored) {
                attachmentService.discardPendingForUser(pending.getId(), principal.userId());
            }
            AgentSendRequest existing = hasText(request.clientRequestId())
                    ? requests.findByKeyAndClientRequestId(principal.keyId(), principal.userId(), request.clientRequestId().trim())
                    : null;
            if (existing != null) {
                if (!payloadHash.equals(existing.getPayloadHash())) {
                    throw new BusinessException(409, "clientRequestId 已用于不同的发信内容");
                }
                if (principal.sendPolicy() == SendPolicy.DIRECT
                        && (ApprovalStatus.APPROVED.equals(existing.getStatus())
                        || ApprovalStatus.FAILED.equals(existing.getStatus()))) {
                    return executeDirect(principal, existing);
                }
                return responseFor(existing, "并发请求已存在，返回当前状态");
            }
            throw ex;
        } catch (RuntimeException ex) {
            for (PendingAttachment pending : stored) {
                attachmentService.discardPendingForUser(pending.getId(), principal.userId());
            }
            throw ex;
        }

        if (!direct) {
            return new AgentSendAcceptResponse(row.getRequestId(), ApprovalStatus.PENDING,
                    principal.sendPolicy().name(), mailboxEmail, null, "已创建待审批请求，用户批准后才会提交");
        }
        return executeDirect(principal, row);
    }

    /** Agent 查询自己发起的直发/审批请求状态。 */
    public AgentSendAcceptResponse status(String rawKey, String requestId) {
        AgentKeyPrincipal principal = keys.authenticate(rawKey);
        AgentSendRequest row = requireOwnedByKey(principal, requestId);
        return responseFor(row, "当前请求状态");
    }

    /**
     * Agent 侧直发失败恢复。只有 DIRECT 请求可用；审批请求必须由工作台处理。
     * UNKNOWN 必须显式确认，避免 Agent 在不确定是否已投递时自动重发。
     */
    public AgentSendAcceptResponse retry(String rawKey, String requestId, boolean confirmResubmit) {
        AgentKeyPrincipal principal = keys.authenticate(rawKey);
        if (principal.sendPolicy() == SendPolicy.FORBIDDEN) {
            throw new BusinessException(403, "该 Agent Key 禁止发信");
        }
        AgentSendRequest row = requireOwnedByKey(principal, requestId);
        if (!SendPolicy.DIRECT.name().equals(row.getSendPolicy())) {
            throw new BusinessException(409, "审批请求请在工作台批准或重试");
        }
        if (principal.sendPolicy() != SendPolicy.DIRECT) {
            throw new BusinessException(409, "该 Key 当前不是直发规则，请在发放审批后处理");
        }
        if (ApprovalStatus.SUBMITTED.equals(row.getStatus())) {
            return responseFor(row, "邮件已提交，无需重试");
        }
        if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
            if (!recoverStaleSubmitting(row)) {
                throw new BusinessException(409, "邮件正在提交中，请稍后查询状态");
            }
            row = requireOwnedByKey(principal, requestId);
            if (ApprovalStatus.SUBMITTING.equals(row.getStatus())) {
                throw new BusinessException(409, "邮件正在提交中，请稍后查询状态");
            }
        }
        if (ApprovalStatus.UNKNOWN.equals(row.getStatus()) && !confirmResubmit) {
            throw new BusinessException(409, "上次提交结果未知，确认检查发件箱且不再重复投递后再重试");
        }
        if (!ApprovalStatus.APPROVED.equals(row.getStatus())
                && !ApprovalStatus.FAILED.equals(row.getStatus())
                && !ApprovalStatus.UNKNOWN.equals(row.getStatus())) {
            throw new BusinessException(409, "当前状态不允许重试");
        }
        return executeDirect(principal, row);
    }

    private AgentSendRequest requireOwnedByKey(AgentKeyPrincipal principal, String requestId) {
        AgentSendRequest row = requests.findByRequestIdAndUser(requestId, principal.userId());
        if (row == null || !principal.keyId().equals(row.getKeyId())) {
            throw new BusinessException(404, "发信请求不存在");
        }
        return row;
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

    private AgentSendAcceptResponse executeDirect(AgentKeyPrincipal principal, AgentSendRequest row) {
        LocalDateTime now = LocalDateTime.now();
        String expected = switch (row.getStatus()) {
            case ApprovalStatus.FAILED -> ApprovalStatus.FAILED;
            case ApprovalStatus.UNKNOWN -> ApprovalStatus.UNKNOWN;
            default -> ApprovalStatus.APPROVED;
        };
        long version = row.getVersion() == null ? 0L : row.getVersion();
        int claimed = requests.claimForSubmission(row.getRequestId(), row.getUserId(), expected, version, now);
        if (claimed == 0) {
            AgentSendRequest current = requests.findByRequestIdAndUser(row.getRequestId(), row.getUserId());
            return responseFor(current, "请求已被其他执行者处理，返回当前状态");
        }
        AgentSendRequest claimedRow = requests.findByRequestIdAndUser(row.getRequestId(), row.getUserId());
        AgentOutgoingMessage message = outgoing(claimedRow, attachmentRows.listByRequestId(row.getRequestId()));
        AgentSubmission result = submitAndRecord(principal, claimedRow, message);
        return new AgentSendAcceptResponse(row.getRequestId(), result.status(), principal.sendPolicy().name(),
                row.getMailboxEmail(), result, directMessage(result));
    }

    /**
     * 审批执行入口：只使用数据库里固定的收件人、正文和附件，不接受客户端重新提交内容。
     * 调用方必须先完成状态认领和授权重查。
     */
    public AgentSubmission submitApproved(AgentKeyPrincipal principal, AgentSendRequest row) {
        AgentOutgoingMessage message = outgoing(row, attachmentRows.listByRequestId(row.getRequestId()));
        return submitAndRecord(principal, row, message);
    }

    AgentSubmission submitAndRecord(AgentKeyPrincipal principal, AgentSendRequest row, AgentOutgoingMessage message) {
        String attachmentProblem = verifyAttachments(row);
        AgentSubmission result;
        if (attachmentProblem != null) {
            result = AgentSubmission.failed(attachmentProblem);
        } else {
            try {
                result = gateway.submit(principal, row.getMailboxEmail(), message);
            } catch (RuntimeException ex) {
                result = AgentSubmission.unknown("邮件已发起提交但结果未知，请先检查发件箱再决定是否重试");
            }
        }
        return recordResult(row, result);
    }

    private AgentSubmission recordResult(AgentSendRequest row, AgentSubmission result) {
        LocalDateTime now = LocalDateTime.now();
        String resultJson;
        try {
            resultJson = json.writeValueAsString(result);
        } catch (Exception ex) {
            resultJson = null;
        }
        LocalDateTime submittedAt = ApprovalStatus.SUBMITTED.equals(result.status()) ? now : null;
        int updated = requests.completeSubmission(row.getRequestId(), row.getUserId(), result.status(), resultJson,
                result.error(), submittedAt, row.getVersion() == null ? 0L : row.getVersion(), now);
        if (updated == 0) {
            return AgentSubmission.unknown("提交结果未能写入本地记录，请检查发件箱确认是否已发送");
        }
        return result;
    }

    private String verifyAttachments(AgentSendRequest row) {
        List<AgentSendAttachment> snapshots = attachmentRows.listByRequestId(row.getRequestId());
        int expected = row.getAttachmentCount() == null ? 0 : row.getAttachmentCount();
        if (snapshots.size() != expected) {
            return "审批附件数量与记录不一致，邮件未提交";
        }
        for (AgentSendAttachment snapshot : snapshots) {
            if (snapshot.getPendingAttachmentId() == null
                    || !attachmentService.verifyPendingForUser(snapshot.getPendingAttachmentId(), row.getUserId(),
                    snapshot.getOriginalName(), snapshot.getFileSize() == null ? 0 : snapshot.getFileSize(),
                    snapshot.getSha256(), snapshot.getMimeType())) {
                return "审批附件已被移除或修改，邮件未提交";
            }
        }
        return null;
    }

    private void persist(AgentSendRequest row, List<PendingAttachment> stored) {
        tx.executeWithoutResult(status -> {
            nativeMailboxes.requireWritableIfNative(row.getMailboxId());
            requests.insert(row);
            for (PendingAttachment pending : stored) {
                AgentSendAttachment attachment = new AgentSendAttachment();
                attachment.setRequestId(row.getRequestId());
                attachment.setPendingAttachmentId(pending.getId());
                attachment.setOriginalName(pending.getOriginalName());
                attachment.setMimeType(pending.getMimeType());
                attachment.setFileSize(pending.getFileSize());
                attachment.setSha256(pending.getSha256());
                attachment.setStoragePath(pending.getStoragePath());
                attachment.setCreatedAt(LocalDateTime.now());
                attachmentRows.insert(attachment);
            }
        });
    }

    private AgentSendRequest newRequest(AgentKeyPrincipal principal, String mailboxEmail, Normalized normalized,
                                        List<DecodedAttachment> decoded, String payloadHash,
                                        AgentSendMailRequest request) {
        AgentSendRequest row = new AgentSendRequest();
        row.setRequestId("asr_" + UUID.randomUUID().toString().replace("-", ""));
        row.setUserId(principal.userId());
        row.setMailboxId(principal.mailboxId());
        row.setMailboxKind(principal.mailboxKind().name());
        row.setMailboxEmail(mailboxEmail);
        row.setKeyId(principal.keyId());
        row.setSendPolicy(principal.sendPolicy().name());
        row.setClientRequestId(hasText(request.clientRequestId()) ? request.clientRequestId().trim() : null);
        row.setPayloadHash(payloadHash);
        row.setRecipientsJson(writeJson(recipients(normalized)));
        row.setSubject(normalized.subject());
        row.setContentText(normalized.contentText());
        row.setContentHtml(normalized.contentHtml());
        row.setAttachmentCount(decoded.size());
        row.setAttempts(0);
        row.setVersion(0L);
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(row.getCreatedAt());
        return row;
    }

    AgentOutgoingMessage outgoing(AgentSendRequest row, List<AgentSendAttachment> attachments) {
        AgentRecipients recipients = readRecipients(row.getRecipientsJson());
        SendPolicy expectedPolicy;
        try {
            expectedPolicy = SendPolicy.parse(row.getSendPolicy());
        } catch (IllegalArgumentException ex) {
            expectedPolicy = SendPolicy.APPROVAL_REQUIRED;
        }
        return new AgentOutgoingMessage(recipients.to(), recipients.cc(), recipients.bcc(), row.getSubject(),
                row.getContentText(), row.getContentHtml(),
                attachments.stream().map(AgentSendAttachment::getPendingAttachmentId).toList(), expectedPolicy);
    }

    private AgentSendAcceptResponse responseFor(AgentSendRequest existing, String message) {
        if (existing == null) {
            throw new BusinessException(404, "发信请求不存在");
        }
        AgentSubmission result = null;
        if (hasText(existing.getResultJson()) && isResultStatus(existing.getStatus())) {
            try {
                AgentSubmission parsed = json.readValue(existing.getResultJson(), AgentSubmission.class);
                result = existing.getStatus().equals(parsed.status())
                        ? parsed : AgentSubmission.statusOnly(existing.getStatus(), existing.getErrorMessage());
            } catch (Exception ignored) {
                result = AgentSubmission.statusOnly(existing.getStatus(), existing.getErrorMessage());
            }
        } else if (!ApprovalStatus.PENDING.equals(existing.getStatus())
                && !ApprovalStatus.APPROVED.equals(existing.getStatus())
                && !ApprovalStatus.SUBMITTING.equals(existing.getStatus())) {
            result = AgentSubmission.statusOnly(existing.getStatus(), existing.getErrorMessage());
        }
        return new AgentSendAcceptResponse(existing.getRequestId(), existing.getStatus(), existing.getSendPolicy(),
                existing.getMailboxEmail(), result, message);
    }

    private boolean isResultStatus(String status) {
        return ApprovalStatus.SUBMITTED.equals(status) || ApprovalStatus.FAILED.equals(status)
                || ApprovalStatus.UNKNOWN.equals(status) || ApprovalStatus.REJECTED.equals(status)
                || ApprovalStatus.CANCELLED.equals(status);
    }

    private String directMessage(AgentSubmission result) {
        return switch (result.status()) {
            case ApprovalStatus.SUBMITTED -> "邮件已提交";
            case ApprovalStatus.FAILED -> "邮件未提交，请修复后重试";
            default -> "邮件提交结果未知，请先检查发件箱";
        };
    }

    private Normalized normalize(AgentSendMailRequest request) {
        String subject = request.subject() == null ? "" : request.subject().trim();
        if (subject.isBlank()) {
            throw new BusinessException(400, "邮件主题不能为空");
        }
        String text = request.contentText();
        String html = request.contentHtml();
        if (!hasText(text) && !hasText(html)) {
            throw new BusinessException(400, "正文不能为空");
        }
        if (!hasText(text)) {
            text = html.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        }
        List<String> to = addresses(request.to(), "收件人", true);
        List<String> cc = addresses(request.cc(), "抄送", false);
        List<String> bcc = addresses(request.bcc(), "密送", false);
        return new Normalized(to, cc, bcc, subject, text, html);
    }

    private List<String> addresses(List<String> values, String field, boolean required) {
        if (values == null || values.isEmpty()) {
            if (required) {
                throw new BusinessException(400, field + "不能为空");
            }
            return List.of();
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                throw new BusinessException(400, field + "地址不能为空");
            }
            try {
                InternetAddress address = new InternetAddress(value.trim(), true);
                address.validate();
                String normalized = address.getAddress();
                if (normalized == null || normalized.isBlank() || normalized.length() > 320) {
                    throw new BusinessException(400, "存在无效的" + field + "地址");
                }
                seen.add(normalized.toLowerCase(Locale.ROOT));
            } catch (AddressException ex) {
                throw new BusinessException(400, "存在无效的" + field + "地址");
            }
        }
        if (required && seen.isEmpty()) {
            throw new BusinessException(400, field + "不能为空");
        }
        return List.copyOf(seen);
    }

    private List<DecodedAttachment> decodeAttachments(List<AgentSendMailRequest.Attachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return List.of();
        }
        long totalEncoded = 0;
        long maxEncoded = Math.max(1, maxAttachmentTotalBytes) * 4 / 3 + 16;
        long maxSingleEncoded = storage.getMaxFileSizeBytes() * 4 / 3 + 16;
        List<DecodedAttachment> decoded = new ArrayList<>();
        for (AgentSendMailRequest.Attachment attachment : attachments) {
            byte[] content;
            String base64 = attachment.contentBase64() == null ? "" : attachment.contentBase64().trim();
            if (base64.length() > maxSingleEncoded) {
                throw new BusinessException(400, "单个附件大小超过限制");
            }
            totalEncoded += base64.length();
            if (totalEncoded > maxEncoded) {
                throw new BusinessException(400, "附件总大小超过限制");
            }
            try {
                content = Base64.getDecoder().decode(base64);
            } catch (IllegalArgumentException ex) {
                try {
                    content = Base64.getUrlDecoder().decode(base64);
                } catch (IllegalArgumentException ignored) {
                    throw new BusinessException(400, "附件内容不是有效的 Base64");
                }
            }
            if (content.length == 0) {
                throw new BusinessException(400, "附件不能为空");
            }
            decoded.add(new DecodedAttachment(attachment.name(), normalizeMimeType(attachment.mimeType()), content));
        }
        return decoded;
    }

    private String normalizeMimeType(String value) {
        if (value == null || value.isBlank()) {
            return "application/octet-stream";
        }
        try {
            return MediaType.parseMediaType(value.trim()).toString();
        } catch (RuntimeException ex) {
            throw new BusinessException(400, "附件 MIME 类型无效");
        }
    }

    private String payloadHash(Normalized normalized, List<DecodedAttachment> attachments, AgentKeyPrincipal principal) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("keyId", principal.keyId());
        canonical.put("mailboxKind", principal.mailboxKind().name());
        canonical.put("mailboxId", principal.mailboxId());
        canonical.put("to", normalized.to());
        canonical.put("cc", normalized.cc());
        canonical.put("bcc", normalized.bcc());
        canonical.put("subject", normalized.subject());
        canonical.put("contentText", normalized.contentText());
        canonical.put("contentHtml", normalized.contentHtml());
        canonical.put("attachments", attachments.stream().map(file -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", file.name());
            item.put("mimeType", file.mimeType());
            item.put("size", file.content().length);
            item.put("sha256", sha256(file.content()));
            return item;
        }).toList());
        return sha256(writeJson(canonical).getBytes(StandardCharsets.UTF_8));
    }

    private AgentRecipients recipients(Normalized normalized) {
        return new AgentRecipients(normalized.to(), normalized.cc(), normalized.bcc());
    }

    private AgentRecipients readRecipients(String value) {
        try {
            return json.readValue(value, AgentRecipients.class);
        } catch (Exception ex) {
            throw new IllegalStateException("审批请求的收件人记录无法读取", ex);
        }
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("无法序列化审批请求", ex);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                builder.append(String.format("%02x", b));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record Normalized(List<String> to, List<String> cc, List<String> bcc, String subject,
                              String contentText, String contentHtml) {
    }

    private record DecodedAttachment(String name, String mimeType, byte[] content) {
    }
}
