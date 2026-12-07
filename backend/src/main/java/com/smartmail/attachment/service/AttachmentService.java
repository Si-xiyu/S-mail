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
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class AttachmentService {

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
        String rawName = file.getOriginalFilename();
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessException(400, "文件名不能为空");
        }
        String originalName = Path.of(rawName.replace('\\', '/')).getFileName().toString();
        if (originalName.isBlank()) {
            throw new BusinessException(400, "文件名不能为空");
        }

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

    public void removePending(Long pendingId) {
        Long userId = UserContext.requireUserId();
        PendingAttachment pending = pendingMapper.findOwnedPending(pendingId, userId);
        if (pending == null) {
            throw new BusinessException(404, "未找到待绑定附件");
        }
        try {
            Files.deleteIfExists(Path.of(pending.getStoragePath()));
        } catch (IOException ignored) {
        }
        pendingMapper.deleteById(pendingId);
    }

    public void bindToMail(Long mailId, List<Long> pendingIds) {
        Long userId = UserContext.requireUserId();
        bindPendingAttachments(userId, mailId, pendingIds);
    }

    public int bindPendingAttachments(Long userId, Long mailId, List<Long> pendingIds) {
        if (pendingIds == null || pendingIds.isEmpty()) {
            return 0;
        }
        int bound = 0;
        for (Long pendingId : pendingIds) {
            PendingAttachment pending = pendingMapper.findOwnedPending(pendingId, userId);
            if (pending == null) {
                throw new BusinessException(400, "待绑定附件不存在或无权操作: " + pendingId);
            }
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
            bound++;
        }
        return bound;
    }

    public org.springframework.core.io.Resource download(Long attachmentId) {
        Long userId = UserContext.requireUserId();
        MailAttachment attachment = mailAttachmentMapper.selectById(attachmentId);
        if (attachment == null) {
            throw new BusinessException(404, "附件不存在");
        }
        if (attachment.getMailId() != null) {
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

    public List<MailAttachment> getRawAttachmentsForMail(Long mailId) {
        return mailAttachmentMapper.listByMailId(mailId);
    }

    public MailAttachment saveImportedAttachment(
            Long userId,
            Long mailId,
            String rawName,
            String mimeType,
            byte[] data
    ) {
        if (data == null || data.length == 0) {
            return null;
        }
        if (data.length > storageConfig.getMaxFileSizeBytes()) {
            throw new BusinessException(400, "远端附件大小超过限制: " + rawName);
        }
        String fallbackName = (rawName == null || rawName.isBlank()) ? "attachment.bin" : rawName;
        String originalName = Path.of(fallbackName.replace('\\', '/')).getFileName().toString();
        if (originalName.isBlank()) {
            originalName = "attachment.bin";
        }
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
            Files.write(dest, data);
        } catch (IOException e) {
            throw new BusinessException(500, "导入附件保存失败: " + e.getMessage());
        }
        MailAttachment attachment = new MailAttachment();
        attachment.setMailId(mailId);
        attachment.setUploaderId(userId);
        attachment.setOriginalName(originalName);
        attachment.setStoragePath(dest.toString());
        attachment.setMimeType(mimeType != null && !mimeType.isBlank() ? mimeType : "application/octet-stream");
        attachment.setFileSize((long) data.length);
        attachment.setSha256(computeSha256(dest));
        attachment.setCreatedAt(LocalDateTime.now());
        mailAttachmentMapper.insert(attachment);
        return attachment;
    }

    public List<AttachmentResponse> getAttachmentsForMail(Long mailId) {
        List<MailAttachment> attachments = mailAttachmentMapper.listByMailId(mailId);
        List<AttachmentResponse> result = new ArrayList<>();
        for (MailAttachment a : attachments) {
            result.add(new AttachmentResponse(
                    a.getId(),
                    a.getOriginalName(),
                    a.getMimeType(),
                    a.getFileSize(),
                    "/api/v1/attachments/" + a.getId() + "/download"
            ));
        }
        return result;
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
