package com.smartmail.attachment.service;

import com.smartmail.attachment.config.AttachmentStorageConfig;
import com.smartmail.attachment.dto.AttachmentResponse;
import com.smartmail.attachment.dto.PendingAttachmentResponse;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.entity.PendingAttachment;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.attachment.mapper.PendingAttachmentMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class AttachmentService {

    /** 崩溃遗留的 CLAIMED 占用超过该时长后可安全回收为 UPLOADED。 */
    private static final Duration CLAIM_TTL = Duration.ofMinutes(15);

    private final AttachmentStorageConfig storageConfig;
    private final PendingAttachmentMapper pendingMapper;
    private final MailAttachmentMapper mailAttachmentMapper;
    private final MailboxItemMapper mailboxItemMapper;

    public AttachmentService(
            AttachmentStorageConfig storageConfig,
            PendingAttachmentMapper pendingMapper,
            MailAttachmentMapper mailAttachmentMapper,
            MailboxItemMapper mailboxItemMapper
    ) {
        this.storageConfig = storageConfig;
        this.pendingMapper = pendingMapper;
        this.mailAttachmentMapper = mailAttachmentMapper;
        this.mailboxItemMapper = mailboxItemMapper;
    }

    public PendingAttachmentResponse upload(MultipartFile file) {
        Long userId = UserContext.requireUserId();
        if (file.isEmpty() || file.getSize() <= 0) {
            throw new BusinessException(400, "附件不能为空");
        }
        if (file.getSize() > storageConfig.getMaxFileSizeBytes()) {
            throw new BusinessException(400, "附件大小超过限制");
        }
        String originalName = safeFileName(file.getOriginalFilename());

        String ext = "";
        int dot = originalName.lastIndexOf('.');
        if (dot >= 0) {
            ext = originalName.substring(dot).replaceAll("[^a-zA-Z0-9._-]", "");
        }
        String storedName = UUID.randomUUID().toString() + ext;
        Path dest = storageConfig.getStoragePath().resolve(storedName).normalize();
        if (!dest.startsWith(storageConfig.getStoragePath())) {
            throw new BusinessException(400, "非法附件路径");
        }

        try {
            Files.copy(file.getInputStream(), dest, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new BusinessException(500, "附件保存失败: " + e.getMessage());
        }

        String sha256 = computeSha256(dest);
        PendingAttachment entity = new PendingAttachment();
        entity.setUploaderId(userId);
        entity.setOriginalName(originalName);
        entity.setStoragePath(dest.toString());
        entity.setMimeType(file.getContentType());
        entity.setFileSize(file.getSize());
        entity.setSha256(sha256);
        entity.setStatus("UPLOADED");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        pendingMapper.insert(entity);

        return new PendingAttachmentResponse(
                entity.getId(),
                entity.getOriginalName(),
                entity.getMimeType(),
                entity.getFileSize(),
                entity.getStatus()
        );
    }

    /**
     * 供 Agent 发信接口使用：以显式用户身份保存附件，不依赖 Web 会话。
     * 附件先保持 UPLOADED，批准并提交时再绑定到邮件；拒绝或取消时由调用方清理。
     */
    public PendingAttachment storeForUser(long userId, String rawName, String mimeType, byte[] content) {
        if (content == null || content.length == 0) {
            throw new BusinessException(400, "附件不能为空");
        }
        if (content.length > storageConfig.getMaxFileSizeBytes()) {
            throw new BusinessException(400, "附件大小超过限制");
        }
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessException(400, "文件名不能为空");
        }
        String originalName = safeFileName(rawName);
        String ext = "";
        int dot = originalName.lastIndexOf('.');
        if (dot >= 0) {
            ext = originalName.substring(dot).replaceAll("[^a-zA-Z0-9._-]", "");
        }
        String storedName = UUID.randomUUID() + ext;
        Path dest = storageConfig.getStoragePath().resolve(storedName).normalize();
        if (!dest.startsWith(storageConfig.getStoragePath())) {
            throw new BusinessException(400, "非法附件路径");
        }
        try {
            Files.write(dest, content);
        } catch (IOException e) {
            throw new BusinessException(500, "附件保存失败: " + e.getMessage());
        }
        PendingAttachment entity = new PendingAttachment();
        entity.setUploaderId(userId);
        entity.setOriginalName(originalName);
        entity.setStoragePath(dest.toString());
        entity.setMimeType(mimeType);
        entity.setFileSize((long) content.length);
        entity.setSha256(computeSha256(dest));
        entity.setStatus("UPLOADED");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        pendingMapper.insert(entity);
        return entity;
    }

    /**
     * 校验待审批附件仍是创建时记录的文件：归属、文件名、大小和 SHA-256 都一致。
     * 防止用户在批准前删除、替换或把附件绑定到其他邮件。
     */
    public boolean verifyPendingForUser(long pendingId, long userId, String expectedName,
                                        long expectedSize, String expectedSha256, String expectedMimeType) {
        PendingAttachment pending = pendingMapper.findOwnedPending(pendingId, userId);
        if (pending == null
                || !Objects.equals(pending.getOriginalName(), expectedName)
                || !Objects.equals(pending.getFileSize(), expectedSize)
                || !Objects.equals(pending.getSha256(), expectedSha256)
                || !Objects.equals(pending.getMimeType(), expectedMimeType)) {
            return false;
        }
        Path path = Path.of(pending.getStoragePath());
        try {
            return Files.exists(path)
                    && Files.size(path) == expectedSize
                    && Objects.equals(expectedSha256, computeSha256(path));
        } catch (IOException ex) {
            return false;
        }
    }

    /** 拒绝或取消未执行的审批时清理尚未绑定的附件文件与记录。 */
    @Transactional
    public void discardPendingForUser(long pendingId, long userId) {
        reclaimStaleClaims(userId);
        PendingAttachment pending = pendingMapper.selectById(pendingId);
        if (pending == null || !Long.valueOf(userId).equals(pending.getUploaderId())) {
            return;
        }
        // 先原子删除仍为 UPLOADED 的行；被占用/绑定时返回 0，绝不删除文件。
        if (pendingMapper.deleteUnclaimed(pendingId, userId) == 0) {
            return;
        }
        deleteStoredFile(pending.getStoragePath());
    }

    @Transactional
    public void removePending(Long pendingId) {
        Long userId = UserContext.requireUserId();
        reclaimStaleClaims(userId);
        PendingAttachment pending = pendingMapper.selectById(pendingId);
        if (pending == null || !Long.valueOf(userId).equals(pending.getUploaderId())) {
            throw new BusinessException(404, "未找到待绑定附件");
        }
        if (!"UPLOADED".equals(pending.getStatus())) {
            throw new BusinessException(409, "附件正在发送或已绑定，不能删除");
        }
        // 条件删除是原子闸门：并发 claim 成功后 deleteUnclaimed 返回 0，文件保持不动。
        if (pendingMapper.deleteUnclaimed(pendingId, userId) == 0) {
            throw new BusinessException(409, "附件正在发送或已绑定，不能删除");
        }
        deleteStoredFile(pending.getStoragePath());
    }

    private void deleteStoredFile(String storagePath) {
        try {
            Files.deleteIfExists(Path.of(storagePath));
        } catch (IOException ex) {
            // 事务会回滚已删除的 DB 行，保留记录以便重试，而不是留下孤儿路径。
            throw new IllegalStateException("待绑定附件文件删除失败: " + storagePath, ex);
        }
    }

    private void reclaimStaleClaims(long uploaderId) {
        LocalDateTime now = LocalDateTime.now();
        pendingMapper.reclaimStaleClaims(uploaderId, now.minus(CLAIM_TTL), now);
    }

    /**
     * 发信前读取并校验待绑定附件，供组装 MIME 使用；不写库。
     * 重复 ID 在提交上游前直接拒绝；任一附件不属于该用户或状态不是 UPLOADED 时同样失败。
     */
    public List<PendingAttachment> requirePendingForUser(long userId, List<Long> pendingIds) {
        List<Long> ids = requireDistinctIds(pendingIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        List<PendingAttachment> result = new ArrayList<>(ids.size());
        for (Long pendingId : ids) {
            PendingAttachment pending = pendingMapper.findOwnedPending(pendingId, userId);
            if (pending == null) {
                throw new BusinessException(400, "待绑定附件不存在或无权操作: " + pendingId);
            }
            result.add(pending);
        }
        return result;
    }

    /**
     * 原生邮箱发信前原子占用附件：重复 ID 直接拒绝，逐个以 UPLOADED→CLAIMED 条件更新，
     * 并发请求中只有一条能占用成功。任一步失败整个占用事务回滚。
     */
    @Transactional
    public List<PendingAttachment> claimForSend(long userId, List<Long> pendingIds) {
        List<Long> ids = requireDistinctIds(pendingIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        List<PendingAttachment> claimed = new ArrayList<>(ids.size());
        LocalDateTime now = LocalDateTime.now();
        // 先回收当前用户崩溃遗留的过期占用，避免永久 CLAIMED 让附件无法再次发送。
        pendingMapper.reclaimStaleClaims(userId, now.minus(CLAIM_TTL), now);
        for (Long pendingId : ids) {
            if (pendingMapper.claim(pendingId, userId, now) != 1) {
                throw new BusinessException(400, "待绑定附件不存在、已被占用或无权操作: " + pendingId);
            }
            PendingAttachment pending = pendingMapper.findOwnedClaimed(pendingId, userId);
            if (pending == null) {
                throw new BusinessException(400, "待绑定附件不存在、已被占用或无权操作: " + pendingId);
            }
            claimed.add(pending);
        }
        return claimed;
    }

    /** 远程提交失败或对账命中既有邮件时释放本次占用，允许同一意图重试。 */
    @Transactional
    public void releaseClaims(long userId, List<Long> pendingIds) {
        if (pendingIds == null || pendingIds.isEmpty()) {
            return;
        }
        Set<Long> unique = new LinkedHashSet<>();
        for (Long pendingId : pendingIds) {
            if (pendingId != null) {
                unique.add(pendingId);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        for (Long pendingId : unique) {
            pendingMapper.release(pendingId, userId, now);
        }
    }

    public void bindToMail(Long mailId, List<Long> pendingIds) {
        Long userId = UserContext.requireUserId();
        bindPendingAttachments(userId, mailId, pendingIds);
    }

    /** 连接邮箱（Gmail/IMAP）沿用原有绑定：只接受 UPLOADED，重复 ID 在写库前拒绝。 */
    public int bindPendingAttachments(Long userId, Long mailId, List<Long> pendingIds) {
        List<Long> ids = requireDistinctIds(pendingIds);
        int bound = 0;
        for (Long pendingId : ids) {
            PendingAttachment pending = pendingMapper.findOwnedPending(pendingId, userId);
            if (pending == null) {
                throw new BusinessException(400, "待绑定附件不存在或无权操作: " + pendingId);
            }
            attach(userId, mailId, pending);
            bound++;
        }
        return bound;
    }

    /** 原生邮箱发信：把已原子占用的附件落为本地邮件附件并更新为 BOUND。 */
    public int bindClaimedAttachments(long userId, long mailId, List<Long> pendingIds) {
        List<Long> ids = requireDistinctIds(pendingIds);
        int bound = 0;
        for (Long pendingId : ids) {
            PendingAttachment pending = pendingMapper.findOwnedClaimed(pendingId, userId);
            if (pending == null) {
                throw new BusinessException(400, "待绑定附件不存在、已被占用或无权操作: " + pendingId);
            }
            attach(userId, mailId, pending);
            bound++;
        }
        return bound;
    }

    private void attach(Long userId, Long mailId, PendingAttachment pending) {
        MailAttachment attachment = new MailAttachment();
        attachment.setMailId(mailId);
        attachment.setUploaderId(userId);
        attachment.setOriginalName(pending.getOriginalName());
        attachment.setStoragePath(pending.getStoragePath());
        attachment.setMimeType(pending.getMimeType());
        attachment.setFileSize(pending.getFileSize());
        attachment.setSha256(pending.getSha256());
        attachment.setCreatedAt(LocalDateTime.now());
        mailAttachmentMapper.insert(attachment);
        pending.setStatus("BOUND");
        pending.setBoundMailId(mailId);
        pending.setUpdatedAt(LocalDateTime.now());
        pendingMapper.updateById(pending);
    }

    private static List<Long> requireDistinctIds(List<Long> pendingIds) {
        if (pendingIds == null || pendingIds.isEmpty()) {
            return List.of();
        }
        Set<Long> unique = new LinkedHashSet<>();
        for (Long pendingId : pendingIds) {
            if (pendingId == null) {
                throw new BusinessException(400, "附件 ID 不能为空");
            }
            if (!unique.add(pendingId)) {
                throw new BusinessException(400, "附件 ID 重复: " + pendingId);
            }
        }
        return List.copyOf(unique);
    }

    public org.springframework.core.io.Resource download(Long attachmentId) {
        return download(attachmentId, null);
    }

    public org.springframework.core.io.Resource download(Long attachmentId, Long accountId) {
        Long userId = UserContext.requireUserId();
        MailAttachment attachment = mailAttachmentMapper.selectById(attachmentId);
        if (attachment == null) {
            throw new BusinessException(404, "附件不存在");
        }
        if (accountId != null) {
            // Scoped callers must resolve the attachment through a mail in that mailbox.
            // A detached upload is not addressable through a mailbox scope, and missing
            // versus inaccessible IDs intentionally return the same 404.
            var item = attachment.getMailId() == null
                    ? null
                    : mailboxItemMapper.findVisibleByUserAndMailAndAccount(userId, attachment.getMailId(), accountId);
            if (item == null) {
                throw new BusinessException(404, "附件不存在或无权访问");
            }
        } else if (attachment.getMailId() != null) {
            var item = mailboxItemMapper.findVisibleByUserAndMail(userId, attachment.getMailId());
            if (item == null) {
                throw new BusinessException(403, "无权下载该附件");
            }
        } else if (!userId.equals(attachment.getUploaderId())) {
            throw new BusinessException(403, "无权下载该附件");
        }
        Path filePath = Path.of(attachment.getStoragePath());
        if (!Files.exists(filePath)) {
            throw new BusinessException(404, "附件文件不存在");
        }
        return new org.springframework.core.io.InputStreamResource(
                () -> {
                    try {
                        return Files.newInputStream(filePath);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }
        ) {
            @Override
            public String getFilename() {
                return attachment.getOriginalName();
            }
            @Override
            public long contentLength() {
                try {
                    return Files.size(filePath);
                } catch (IOException e) {
                    return attachment.getFileSize();
                }
            }
        };
    }

    public String getMimeType(Long attachmentId) {
        MailAttachment attachment = mailAttachmentMapper.selectById(attachmentId);
        if (attachment == null) {
            return "application/octet-stream";
        }
        return attachment.getMimeType() != null ? attachment.getMimeType() : "application/octet-stream";
    }

    public List<AttachmentResponse> getAttachmentsForMail(Long mailId) {
        return getAttachmentsForMail(mailId, null);
    }

    public List<AttachmentResponse> getAttachmentsForMail(Long mailId, Long accountId) {
        List<MailAttachment> attachments = mailAttachmentMapper.listByMailId(mailId);
        List<AttachmentResponse> result = new ArrayList<>();
        for (MailAttachment a : attachments) {
            String downloadUrl = "/api/v1/attachments/" + a.getId() + "/download"
                    + (accountId == null ? "" : "?accountId=" + accountId);
            result.add(new AttachmentResponse(
                    a.getId(),
                    a.getOriginalName(),
                    a.getMimeType(),
                    a.getFileSize(),
                    downloadUrl
            ));
        }
        return result;
    }

    private String safeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessException(400, "文件名不能为空");
        }
        try {
            Path fileName = Path.of(rawName.replace('\\', '/')).getFileName();
            if (fileName == null || fileName.toString().isBlank()) {
                throw new BusinessException(400, "文件名不能为空");
            }
            return fileName.toString();
        } catch (InvalidPathException ex) {
            throw new BusinessException(400, "文件名无效");
        }
    }

    private String computeSha256(Path filePath) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream is = Files.newInputStream(filePath)) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = is.read(buf)) != -1) {
                    digest.update(buf, 0, read);
                }
            }
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException | IOException e) {
            return null;
        }
    }
}
