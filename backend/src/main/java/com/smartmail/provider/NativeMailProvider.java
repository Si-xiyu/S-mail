package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.nativemail.NativeMailboxRepository;
import com.smartmail.nativemail.NativeMailboxService;
import com.smartmail.nativemail.NativeServerClient;
import com.smartmail.nativemail.NativeServerException;
import com.smartmail.nativemail.NativeServerProperties;
import com.smartmail.nativemail.NativeSubmissionRepository;
import jakarta.mail.Message;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/**
 * 原生邮箱 Provider：把 Server 的内部邮件接口适配到现有统一收件箱同步/发信流程。
 *
 * <p>原生邮箱没有远端文件夹和已读状态：所有入站邮件落在 INBOX，已读/星标只由 Core 维护；
 * 同步时跳过已缓存消息，避免把本地已读状态重置。超大原文用详情＋附件接口拼装成 MIME。
 */
@Component
class NativeMailProvider implements MailProvider {
    private static final long MAX_SEND_ATTACHMENT = 25L * 1024 * 1024;

    private final NativeMailboxService nativeMailboxes;
    private final NativeServerClient client;
    private final NativeServerProperties properties;
    private final NativeSubmissionRepository submissions;
    private final ProviderMessageRepository links;

    NativeMailProvider(NativeMailboxService nativeMailboxes, NativeServerClient client,
                       NativeServerProperties properties, NativeSubmissionRepository submissions,
                       ProviderMessageRepository links) {
        this.nativeMailboxes = nativeMailboxes;
        this.client = client;
        this.properties = properties;
        this.submissions = submissions;
        this.links = links;
    }

    @Override
    public String type() {
        return "NATIVE";
    }

    @Override
    public Batch sync(Account account, Set<String> newestCachedKeys) {
        NativeMailboxRepository.Row mailbox = nativeMailboxes.requireActiveAccount(account.id());
        if (mailbox.serverMailboxId() == null) {
            throw new BusinessException(409, "原生邮箱尚未完成创建，请稍后重试");
        }
        String serverId = mailbox.serverMailboxId();
        Set<String> cached = new LinkedHashSet<>(links.allCachedKeys(account.id()));
        List<Change> changes = new ArrayList<>();
        int pageSize = properties.getSyncPageSize();
        for (int page = 0; page < properties.getSyncMaxPages(); page++) {
            NativeServerClient.MessagePage result = client.listMessages(serverId, pageSize, page * pageSize);
            if (result == null || result.items() == null || result.items().isEmpty()) break;
            boolean fresh = false;
            for (NativeServerClient.MessageSummary summary : result.items()) {
                if (cached.contains(summary.id())) continue;
                byte[] raw = rawMessage(serverId, summary);
                if (raw == null) continue;
                fresh = true;
                changes.add(new Change(summary.id(), null, "INBOX", false, false,
                        instant(summary.receivedAt()), raw, false));
            }
            // 列表按 receivedAt 降序；整页都已缓存说明更旧的也已经同步过。
            if (!fresh || result.items().size() < pageSize) break;
            if (result.total() > 0 && (long) (page + 1) * pageSize >= result.total()) break;
        }
        return new Batch(null, changes);
    }

    private byte[] rawMessage(String serverId, NativeServerClient.MessageSummary summary) {
        try {
            if (summary.sizeBytes() > 0 && summary.sizeBytes() <= properties.getMaxRawBytes()) {
                return client.downloadRaw(serverId, summary.id());
            }
            return synthesizedMessage(serverId, summary.id());
        } catch (NativeServerException ex) {
            if (ex.hasStatus(404) || ex.hasStatus(410)) return null;
            throw ex;
        }
    }

    /** 超过原文上限或原文不可用时，用详情与附件接口拼装等价 MIME，保证正文和附件仍可读。 */
    private byte[] synthesizedMessage(String serverId, String messageId) {
        NativeServerClient.MessageDetail detail = client.getMessage(serverId, messageId);
        if (detail == null) return null;
        try {
            var message = new MimeMessage(Session.getInstance(new Properties()));
            String from = detail.from() == null || detail.from().address() == null
                    ? "unknown@invalid" : detail.from().address();
            String name = detail.from() == null ? null : detail.from().name();
            message.setFrom(name == null || name.isBlank()
                    ? new InternetAddress(from) : new InternetAddress(from, name, "UTF-8"));
            add(message, Message.RecipientType.TO, detail.to());
            add(message, Message.RecipientType.CC, detail.cc());
            message.setSubject(detail.subject() == null ? "" : detail.subject(), "UTF-8");
            if (detail.rfcMessageId() != null) message.setHeader("Message-ID", detail.rfcMessageId());
            message.setSentDate(java.util.Date.from(instant(detail.receivedAt())));

            var mixed = new MimeMultipart("mixed");
            var body = new MimeBodyPart();
            if (detail.html() == null || detail.html().isBlank()) {
                body.setText(detail.text() == null ? "" : detail.text(), "UTF-8");
            } else {
                var alternative = new MimeMultipart("alternative");
                var text = new MimeBodyPart();
                text.setText(detail.text() == null ? "" : detail.text(), "UTF-8");
                alternative.addBodyPart(text);
                var html = new MimeBodyPart();
                html.setContent(detail.html(), "text/html; charset=UTF-8");
                alternative.addBodyPart(html);
                body.setContent(alternative);
            }
            mixed.addBodyPart(body);
            if (detail.attachments() != null) {
                long total = 0;
                for (NativeServerClient.AttachmentInfo attachment : detail.attachments()) {
                    if (attachment.sizeBytes() > MAX_SEND_ATTACHMENT || total + attachment.sizeBytes() > MAX_SEND_ATTACHMENT) {
                        continue;
                    }
                    byte[] bytes = client.downloadAttachment(serverId, messageId, attachment.id());
                    if (bytes == null) continue;
                    total += bytes.length;
                    var part = new MimeBodyPart();
                    part.setContent(bytes, attachment.contentType() == null
                            ? "application/octet-stream" : attachment.contentType());
                    part.setFileName(attachment.filename());
                    part.setDisposition(Part.ATTACHMENT);
                    mixed.addBodyPart(part);
                }
            }
            message.setContent(mixed);
            message.saveChanges();
            var out = new ByteArrayOutputStream();
            message.writeTo(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("无法从原生邮箱服务重建邮件 " + messageId, ex);
        }
    }

    private void add(MimeMessage message, Message.RecipientType type, List<NativeServerClient.Address> addresses)
            throws Exception {
        if (addresses == null) return;
        for (NativeServerClient.Address address : addresses) {
            if (address == null || address.address() == null || address.address().isBlank()) continue;
            message.addRecipient(type, address.name() == null || address.name().isBlank()
                    ? new InternetAddress(address.address())
                    : new InternetAddress(address.address(), address.name(), "UTF-8"));
        }
    }

    @Override
    public void updateFlags(Account account, String key, Boolean read, Boolean starred) {
        // Server 不保存已读/星标；Core 只更新本地邮箱条目。
    }

    @Override
    public Submission send(Account account, MimeMessage message, String threadKey) throws Exception {
        NativeMailboxRepository.Row mailbox = nativeMailboxes.requireActiveAccount(account.id());
        if (mailbox.serverMailboxId() == null) {
            throw new BusinessException(409, "原生邮箱尚未完成创建，请稍后重试");
        }
        NativeServerClient.SubmitRequest request = submitRequest(message);
        String idempotencyKey = submissions.createIntent(mailbox.id());
        try {
            NativeServerClient.Submission submitted = client.submit(mailbox.serverMailboxId(), request, idempotencyKey);
            if (submitted == null || submitted.submissionId() == null) {
                submissions.markAmbiguous(mailbox.id(), idempotencyKey, "服务端未返回 submissionId");
                throw new BusinessException(503, "发信结果未确认，请先在发件箱核对后重试");
            }
            submissions.markSubmitted(mailbox.id(), idempotencyKey, submitted);
            return new Submission("native:" + submitted.submissionId(), null);
        } catch (NativeServerException ex) {
            if (ex.hasStatus(404) || ex.hasStatus(410)) {
                submissions.markFailed(mailbox.id(), idempotencyKey, ex.getMessage());
                throw new BusinessException(410, "原生邮箱已永久删除，无法发信");
            }
            if (ex.isRetryable()) {
                // 超时可能已被 Server 接受：先按收件人集合与时间窗对账，避免重复提交。
                NativeServerClient.Submission recovered = recover(mailbox, message);
                if (recovered != null) {
                    submissions.markSubmitted(mailbox.id(), idempotencyKey, recovered);
                    return new Submission("native:" + recovered.submissionId(), null);
                }
                submissions.markAmbiguous(mailbox.id(), idempotencyKey, ex.getMessage());
                throw new BusinessException(503, "发信结果未确认，请先在发件箱核对后重试");
            }
            submissions.markFailed(mailbox.id(), idempotencyKey, ex.getMessage());
            throw new BusinessException(ex.hasStatus(413) ? 413 : 400, ex.getMessage());
        }
    }

    private NativeServerClient.Submission recover(NativeMailboxRepository.Row mailbox, MimeMessage message) {
        try {
            NativeServerClient.SubmissionPage page = client.listSubmissions(mailbox.serverMailboxId(), 20, 0);
            if (page == null || page.items() == null) return null;
            Set<String> wanted = recipients(message);
            for (NativeServerClient.Submission item : page.items()) {
                if (item.recipients() == null || !wanted.equals(Set.copyOf(item.recipients()))) continue;
                Instant submitted = instantOrNull(item.submittedAt());
                if (submitted == null || submitted.isAfter(Instant.now().minusSeconds(600))) {
                    return item;
                }
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    @Override
    public void afterSend(Account account, long localMailId, Submission submission) {
        if (submission == null || submission.key() == null || !submission.key().startsWith("native:")) return;
        submissions.bindMail(submission.key().substring("native:".length()), localMailId);
    }

    private NativeServerClient.SubmitRequest submitRequest(MimeMessage message) throws Exception {
        var out = new ByteArrayOutputStream();
        message.writeTo(out);
        var content = new MimeContent(out.toByteArray(), Integer.MAX_VALUE,
                (int) MAX_SEND_ATTACHMENT, 100);
        List<NativeServerClient.SubmitAttachment> attachments = new ArrayList<>();
        for (MimeContent.File file : content.files) {
            attachments.add(new NativeServerClient.SubmitAttachment(file.name(), file.type(),
                    Base64.getEncoder().encodeToString(file.data())));
        }
        return new NativeServerClient.SubmitRequest(
                addresses(message, Message.RecipientType.TO),
                addresses(message, Message.RecipientType.CC),
                addresses(message, Message.RecipientType.BCC),
                content.message.getSubject(),
                content.plain,
                content.html,
                attachments,
                header(content.message, "In-Reply-To"),
                references(content.message));
    }

    private List<String> addresses(MimeMessage message, Message.RecipientType type) throws Exception {
        var result = new ArrayList<String>();
        var addresses = message.getRecipients(type);
        if (addresses == null) return result;
        for (var address : addresses) {
            String value = MimeContent.address(address).trim().toLowerCase(Locale.ROOT);
            if (!value.isBlank()) result.add(value);
        }
        return result;
    }

    private Set<String> recipients(MimeMessage message) throws Exception {
        var result = new LinkedHashSet<String>();
        for (Message.RecipientType type : List.of(Message.RecipientType.TO,
                Message.RecipientType.CC, Message.RecipientType.BCC)) {
            result.addAll(addresses(message, type));
        }
        return result;
    }

    private List<String> references(MimeMessage message) throws Exception {
        String value = header(message, "References");
        if (value == null || value.isBlank()) return List.of();
        return java.util.Arrays.stream(value.trim().split("\\s+")).filter(part -> !part.isBlank()).toList();
    }

    private String header(MimeMessage message, String name) throws Exception {
        String[] values = message.getHeader(name);
        return values == null || values.length == 0 ? null : values[0];
    }

    private Instant instant(String value) {
        Instant parsed = instantOrNull(value);
        return parsed == null ? Instant.now() : parsed;
    }

    private Instant instantOrNull(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }
}
