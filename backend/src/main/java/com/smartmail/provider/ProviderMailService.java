package com.smartmail.provider;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.analysis.service.AnalysisService;
import com.smartmail.attachment.config.AttachmentStorageConfig;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.dto.MailSendResponse;
import com.smartmail.mail.dto.SendMailRequest;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.nativemail.NativeMailboxGuard;
import com.smartmail.nativemail.NativeMailboxRepository;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.service.UserSettingService;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ProviderMailService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ProviderMailService.class);
    private final AccountRepository accounts;
    private final ProviderMessageRepository links;
    private final GmailProvider gmail;
    private final ImapSmtpProvider imap;
    private final NativeMailProvider nativeMail;
    private final NativeMailboxRepository nativeMailboxes;
    private final NativeMailboxGuard nativeGuard;
    private final MailMessageMapper messages;
    private final MailboxItemMapper items;
    private final MailRecipientMapper recipients;
    private final MailAttachmentMapper attachments;
    private final AttachmentStorageConfig storage;
    private final AttachmentService attachmentService;
    private final AnalysisService analysis;
    private final UserSettingService settings;
    private final TransactionTemplate tx;
    private final boolean ai;
    private final Set<Long> syncing = ConcurrentHashMap.newKeySet();

    ProviderMailService(AccountRepository accounts, ProviderMessageRepository links, GmailProvider gmail,
                        ImapSmtpProvider imap, NativeMailProvider nativeMail, NativeMailboxRepository nativeMailboxes,
                        NativeMailboxGuard nativeGuard,
                        MailMessageMapper messages, MailboxItemMapper items, MailRecipientMapper recipients,
                        MailAttachmentMapper attachments, AttachmentStorageConfig storage, AttachmentService attachmentService,
                        AnalysisService analysis, UserSettingService settings, TransactionTemplate tx,
                        @Value("${smartmail.ai.enabled:true}") boolean ai) {
        this.accounts = accounts;
        this.links = links;
        this.gmail = gmail;
        this.imap = imap;
        this.nativeMail = nativeMail;
        this.nativeMailboxes = nativeMailboxes;
        this.nativeGuard = nativeGuard;
        this.messages = messages;
        this.items = items;
        this.recipients = recipients;
        this.attachments = attachments;
        this.storage = storage;
        this.attachmentService = attachmentService;
        this.analysis = analysis;
        this.settings = settings;
        this.tx = tx;
        this.ai = ai;
    }

    public List<Map<String, Object>> accounts() {
        var rows = accounts.list(UserContext.requireUserId());
        for (var item : rows) {
            if (item.get("id") instanceof Number id) {
                nativeMailboxes.findById(id.longValue()).ifPresent(nativeRow -> {
                    item.put("native", true);
                    item.put("address", nativeRow.address());
                    item.put("status", nativeRow.status());
                    item.put("generation", nativeRow.serverGeneration());
                    item.put("connected", nativeRow.active());
                    item.put("deleting", nativeRow.deleting());
                    if (nativeRow.deletedAt() != null) item.put("deletedAt", nativeRow.deletedAt());
                });
            }
        }
        return rows;
    }

    public long connect(AccountCredentials credentials) {
        long user = UserContext.requireUserId();
        ImapSmtpSettings settings = imap.resolve(credentials);
        String email = credentials.email().trim().toLowerCase(Locale.ROOT);
        ProviderConnectionTest test = imap.test(settings, email, credentials.secret());
        if (!test.ok()) {
            throw new BusinessException(400, "IMAP 或 SMTP 验证失败，请检查授权码与服务配置（"
                    + test.imapMessage() + "；" + test.smtpMessage() + "）");
        }
        Long bound = tx.execute(status -> {
            boolean changed = accounts.find(user, settings.preset(), email).map(existing -> {
                boolean upstreamChanged = upstreamChanged(existing, settings);
                if (upstreamChanged) resetProviderCache(user, existing.id());
                return upstreamChanged;
            }).orElse(false);
            return accounts.bind(user, settings.preset(), email, credentials.secret(), settings, changed);
        });
        return bound == null ? 0 : bound;
    }

    private boolean upstreamChanged(MailProvider.Account existing, ImapSmtpSettings next) {
        ImapSmtpSettings previous;
        try {
            previous = existing.settings() != null ? existing.settings() : imap.settings(existing);
        } catch (RuntimeException ex) {
            return true;
        }
        return !next.equals(previous);
    }

    private void resetProviderCache(long user, long accountId) {
        // A different upstream mailbox must not resolve cached UID keys or update the old server's items.
        links.deleteForAccount(accountId);
        items.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<MailboxItem>()
                .eq("user_id", user).eq("account_id", accountId)
                .set("deleted_flag", true).set("updated_at", LocalDateTime.now()));
    }

    public long connect(String type, String email, String secret) {
        return connect(AccountCredentials.legacy(type, email, secret));
    }

    public ProviderConnectionTest testConnection(AccountCredentials credentials) {
        UserContext.requireUserId();
        ImapSmtpSettings settings = imap.resolve(credentials);
        return imap.test(settings, credentials.email().trim().toLowerCase(Locale.ROOT), credentials.secret());
    }

    public void disconnect(long id) {
        long user = UserContext.requireUserId();
        var account = accounts.require(user, id, false);
        if ("NATIVE".equals(account.provider())) {
            throw new BusinessException(400, "原生邮箱请使用永久删除，而不是断开连接");
        }
        String secret = accounts.remove(user, id);
        if ("GMAIL".equals(account.provider()) && secret != null) {
            try { gmail.revoke(secret); }
            catch (RuntimeException ignored) {
                throw new BusinessException(400, "本地已断开，Google 撤销失败，请在 Google 账户中移除应用授权");
            }
        }
    }

    public int sync(long id) {
        return sync(accounts.require(UserContext.requireUserId(), id, false));
    }

    @Scheduled(fixedDelayString = "${smartmail.provider-sync-delay-ms:90000}")
    void scheduledSync() {
        for (var account : accounts.due()) {
            try {
                if (account.secret() == null && !"NATIVE".equals(account.provider())) {
                    tx.executeWithoutResult(status -> {
                        var current = accounts.require(account.userId(), account.id(), true);
                        if (current.revision() == account.revision()) {
                            accounts.failure(account.id(), "邮箱凭据无法解密，请重新授权");
                        }
                    });
                } else {
                    sync(account);
                }
            } catch (BusinessException ignored) {
                // Per-account errors are visible in the account list.
            }
        }
    }

    private int sync(MailProvider.Account snapshot) {
        if (snapshot.secret() == null && !"NATIVE".equals(snapshot.provider())) {
            throw new BusinessException(400, "请先连接邮箱");
        }
        if (!syncing.add(snapshot.id())) return 0;
        try {
            var batch = provider(snapshot).sync(snapshot, links.newestCachedKeys(snapshot.id(), 90),
                    links.retryKeys(snapshot.id()));
            Integer count = tx.execute(status -> {
                var current = accounts.require(snapshot.userId(), snapshot.id(), true);
                if (current.revision() != snapshot.revision()) return 0;
                int changed = 0;
                for (var change : batch.changes()) changed += apply(snapshot, change);
                if (snapshot.settings() == null && !"GMAIL".equals(snapshot.provider())) {
                    // Pin legacy QQ/PROJECT rows to the endpoints used for this successful sync.
                    try { accounts.pinSettings(snapshot.id(), imap.settings(snapshot)); }
                    catch (RuntimeException ignored) { }
                }
                accounts.progress(snapshot.id(), batch.cursor());
                return changed;
            });
            return count == null ? 0 : count;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Provider 同步失败: account={} provider={} error={}",
                    snapshot.id(), snapshot.provider(), ex.toString(), ex);
            String reason = "邮箱同步失败，请检查授权或服务连通性后重试";
            tx.executeWithoutResult(status -> {
                var current = accounts.require(snapshot.userId(), snapshot.id(), true);
                if (current.revision() == snapshot.revision()) {
                    accounts.failure(snapshot.id(), reason);
                }
            });
            throw new BusinessException(400, reason);
        } finally {
            syncing.remove(snapshot.id());
        }
    }

    private int apply(MailProvider.Account account, MailProvider.Change change) {
        String identity = identity(account, change.key());
        var link = links.byKey(account.id(), change.key());
        MailMessage cached = link.isPresent() ? messages.selectById(link.get().mailId())
                : messages.selectOne(new QueryWrapper<MailMessage>().eq("message_no", identity));
        LocalDateTime when = change.receivedAt() == null ? LocalDateTime.now()
                : change.receivedAt().atZone(ZoneId.systemDefault()).toLocalDateTime();
        MimeContent mime = null;
        boolean parseFailed = false;
        if (change.mime() != null) {
            try { mime = new MimeContent(change.mime()); }
            catch (Exception ignored) { parseFailed = true; }
        }
        boolean retryBody = change.retryBody() || parseFailed;
        if (cached != null) {
            updateItem(account, cached.getId(), change);
            if (change.removed()) {
                links.bodyResolved(account.id(), change.key());
                return 0;
            }
            if (link.isPresent()) {
                if (mime != null && (link.get().needsBody() || retryBody)) {
                    try {
                        hydrate(account, cached, change, mime, when);
                        links.bodyResolved(account.id(), change.key());
                    } catch (Exception ignored) {
                        // Keep needs_body set so the next sync fetches this message again.
                    }
                } else if (!retryBody && link.get().needsBody()) {
                    links.bodyResolved(account.id(), change.key());
                }
                if (retryBody) links.bodyNeedsRetry(account.id(), change.key());
                return 0;
            }
            if (mime != null) {
                try {
                    hydrate(account, cached, change, mime, when);
                    retryBody = false;
                } catch (Exception ignored) {
                    retryBody = true;
                }
            }
            links.insert(account.id(), change.key(), cached.getId(),
                    mime == null ? null : mime.messageId(), change.threadKey(), retryBody);
            return 0;
        }
        if (change.removed()) return 0;
        String internetId = mime == null ? null : mime.messageId();
        if ("SENT".equals(change.folder()) && internetId != null) {
            var pending = links.localSubmission(account.id(), internetId);
            if (pending.isPresent()) {
                var matched = pending.get();
                links.reconcile(account.id(), matched.remoteKey(), change.key(), change.threadKey());
                updateItem(account, matched.mailId(), change);
                return 0;
            }
        }
        MailMessage message = new MailMessage();
        message.setMessageNo(identity);
        message.setCreatedAt(LocalDateTime.now());
        if (mime == null) {
            placeholderMessage(message, when);
        } else {
            try {
                fillMessage(account, message, mime, when, change.threadKey());
            } catch (Exception ignored) {
                placeholderMessage(message, when);
                retryBody = true;
            }
        }
        try {
            messages.insert(message);
            links.insert(account.id(), change.key(), message.getId(), internetId, change.threadKey(), retryBody);
            if (mime != null) {
                saveRecipients(message.getId(), "TO", mime.message.getRecipients(Message.RecipientType.TO), "RECEIVED");
                saveRecipients(message.getId(), "CC", mime.message.getRecipients(Message.RecipientType.CC), "RECEIVED");
                for (var file : mime.files) saveAttachment(account.userId(), message.getId(), file);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to cache provider mail", ex);
        }
        var entry = entry(account, message.getId(), change.folder(), change.read(), change.starred(), when);
        if (ai && "INBOX".equals(change.folder()) && Boolean.TRUE.equals(settings.ensure(account.userId()).getAiEnabled())) {
            analysis.createTask(entry.getId(), message.getId(), account.userId());
        }
        return 1;
    }

    private void placeholderMessage(MailMessage message, LocalDateTime when) {
        message.setSenderId(0L);
        message.setSenderEmail("(未知发件人)");
        message.setSubject("(正文过大或邮件格式无法读取)");
        message.setContentText("");
        message.setContentHtml(null);
        message.setHasAttachment(false);
        message.setSentAt(when);
    }

    private void fillMessage(MailProvider.Account account, MailMessage message, MimeContent mime,
                             LocalDateTime when, String threadKey) throws Exception {
        message.setSenderId(0L);
        message.setSenderEmail("(未知发件人)");
        message.setSubject("(正文过大或邮件格式无法读取)");
        message.setContentText("");
        message.setSentAt(when);
        Address[] from = mime.message.getFrom();
        if (from != null && from.length > 0) message.setSenderEmail(MimeContent.cap(MimeContent.address(from[0]), 128));
        message.setReplyTo(mime.replyTo());
        message.setSubject(Optional.ofNullable(MimeContent.cap(mime.message.getSubject(), 255)).orElse("(无主题)"));
        message.setContentText(Optional.ofNullable(mime.plain).orElse(""));
        message.setContentHtml(mime.html);
        message.setHasAttachment(!mime.files.isEmpty());
        var thread = links.byThread(account.id(), threadKey);
        var parent = links.byInternetId(account.id(), MimeContent.messageId(
                mime.message.getHeader("In-Reply-To", null)));
        parent.ifPresent(ref -> message.setParentMailId(ref.mailId()));
        if (thread.isEmpty()) thread = parent;
        thread.map(ref -> messages.selectById(ref.mailId())).ifPresent(anchor ->
                message.setThreadId(anchor.getThreadId() == null ? anchor.getId() : anchor.getThreadId()));
    }

    private void hydrate(MailProvider.Account account, MailMessage message, MailProvider.Change change,
                         MimeContent mime, LocalDateTime when) throws Exception {
        fillMessage(account, message, mime, when, change.threadKey());
        messages.updateById(message);
        Long recipientCount = recipients.selectCount(new QueryWrapper<MailRecipient>().eq("mail_id", message.getId()));
        if (recipientCount == null || recipientCount == 0) {
            saveRecipients(message.getId(), "TO", mime.message.getRecipients(Message.RecipientType.TO), "RECEIVED");
            saveRecipients(message.getId(), "CC", mime.message.getRecipients(Message.RecipientType.CC), "RECEIVED");
        }
        Long attachmentCount = attachments.selectCount(new QueryWrapper<MailAttachment>().eq("mail_id", message.getId()));
        if (attachmentCount == null || attachmentCount == 0) {
            for (var file : mime.files) saveAttachment(account.userId(), message.getId(), file);
        }
    }

    private void updateItem(MailProvider.Account account, long mailId, MailProvider.Change change) {
        var entry = items.selectOne(new QueryWrapper<MailboxItem>().eq("mail_id", mailId)
                .eq("user_id", account.userId()).eq("account_id", account.id()));
        if (entry == null) return;
        entry.setDeletedFlag(change.removed());
        if (!change.removed()) {
            // The mailbox service represents this special folder with a retained original folder.
            if (!Objects.equals(entry.getFolder(), change.folder())) entry.setOriginalFolder(null);
            entry.setFolder(change.folder());
            entry.setReadFlag(change.read());
            entry.setStarFlag(change.starred());
        }
        items.updateById(entry);
    }

    public boolean updateFlags(long itemId, Boolean read, Boolean starred) {
        long user = UserContext.requireUserId();
        var item = items.selectById(itemId);
        if (item == null || !Objects.equals(item.getUserId(), user) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮箱条目不存在");
        }
        if (item.getAccountId() == null) return false;
        tx.executeWithoutResult(status -> {
            var account = accounts.require(user, item.getAccountId(), true);
            if ("NATIVE".equals(account.provider())) {
                // 原生邮箱的已读/星标只由 Core 维护；删除中的邮箱先失败关闭。
                nativeGuard.requireActiveIfNative(account.id());
            } else {
                var link = links.byMail(account.id(), item.getMailId());
                if (account.secret() == null) throw new BusinessException(400, "邮箱账号已断开");
                if (link.isEmpty() || link.get().remoteKey().startsWith("local:")) {
                    throw new BusinessException(400, "邮件尚未同步到外部邮箱");
                }
                try {
                    provider(account).updateFlags(account, link.get().remoteKey(), read, starred);
                } catch (Exception ex) {
                    throw new BusinessException(400, "远端邮件状态更新失败，请同步后重试");
                }
            }
            var changes = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<MailboxItem>()
                    .eq("id", itemId).eq("user_id", user);
            if (read != null) changes.set("read_flag", read);
            if (starred != null) changes.set("star_flag", starred);
            items.update(null, changes.set("updated_at", LocalDateTime.now()));
            accounts.bumpRevision(account.id());
        });
        return true;
    }

    public Optional<MailSendResponse> sendIfConnected(SendMailRequest request) {
        long user = UserContext.requireUserId();
        Long id = request.accountId();
        MailboxItem parent = request.parentMailId() == null ? null : items.findVisibleByUserAndMail(user, request.parentMailId());
        if (id == null && parent != null) id = parent.getAccountId();
        if (id == null) return Optional.empty();
        if (request.parentMailId() != null && parent == null) throw new BusinessException(404, "原邮件不存在");
        long senderAccount = id;
        return Optional.ofNullable(tx.execute(status -> {
            var account = accounts.require(user, senderAccount, true);
            if ("NATIVE".equals(account.provider())) {
                nativeGuard.requireActiveIfNative(account.id());
            } else if (account.secret() == null) {
                throw new BusinessException(400, "发件账号已断开，请先连接");
            }
            return send(account, request);
        }));
    }

    /** Agent 发信使用显式账户和邮箱 ID，不依赖 Web 会话。 */
    public MailSendResponse sendForUser(long userId, long accountId, SendMailRequest request) {
        MailSendResponse response = tx.execute(status -> {
            var account = accounts.require(userId, accountId, true);
            if ("NATIVE".equals(account.provider())) {
                nativeGuard.requireActiveIfNative(account.id());
            } else if (account.secret() == null) {
                throw new BusinessException(400, "发件账号已断开，请先连接");
            }
            return send(account, request);
        });
        if (response == null) throw new BusinessException(400, "邮件提交失败或结果未知");
        return response;
    }

    /** 读取已连接邮箱的当前地址，用于确认 Agent Key 的绑定身份没有变化。 */
    public String mailboxEmail(long userId, long accountId) {
        return accounts.require(userId, accountId, false).email();
    }

    private MailSendResponse send(MailProvider.Account account, SendMailRequest request) {
        LocalDateTime now = LocalDateTime.now();
        MailMessage message = new MailMessage();
        message.setSenderId(account.userId());
        message.setSenderEmail(account.email());
        message.setMessageNo("SM-" + UUID.randomUUID());
        message.setSubject(request.subject());
        message.setContentText(request.contentText());
        message.setContentHtml(request.contentHtml());
        message.setHasAttachment(request.pendingAttachmentIds() != null && !request.pendingAttachmentIds().isEmpty());
        message.setParentMailId(request.parentMailId());
        if (request.parentMailId() != null) {
            var parent = messages.selectById(request.parentMailId());
            message.setThreadId(parent.getThreadId() == null ? parent.getId() : parent.getThreadId());
        }
        message.setSentAt(now);
        message.setCreatedAt(now);
        boolean providerCallStarted = false;
        try {
            messages.insert(message);
            // 使用邮箱所属用户显式绑定，Agent 的纯 Key 请求没有 Web 会话。
            attachmentService.bindPendingAttachments(account.userId(), message.getId(), request.pendingAttachmentIds());
            var outgoing = new MimeMessage(Session.getInstance(new Properties()));
            outgoing.setFrom(new InternetAddress(account.email(), true));
            outgoing.setSubject(request.subject(), "UTF-8");
            outgoing.setSentDate(new Date());
            setRecipients(outgoing, Message.RecipientType.TO, request.to());
            setRecipients(outgoing, Message.RecipientType.CC, request.cc());
            setRecipients(outgoing, Message.RecipientType.BCC, request.bcc());
            var mixed = new MimeMultipart("mixed");
            var body = new MimeBodyPart();
            if (request.contentHtml() == null || request.contentHtml().isBlank()) {
                body.setText(request.contentText(), "UTF-8");
            } else {
                var alternative = new MimeMultipart("alternative");
                var text = new MimeBodyPart();
                text.setText(request.contentText(), "UTF-8");
                alternative.addBodyPart(text);
                var html = new MimeBodyPart();
                html.setContent(request.contentHtml(), "text/html; charset=UTF-8");
                alternative.addBodyPart(html);
                body.setContent(alternative);
            }
            mixed.addBodyPart(body);
            for (var file : attachments.listByMailId(message.getId())) {
                var part = new MimeBodyPart();
                part.attachFile(file.getStoragePath());
                part.setFileName(file.getOriginalName());
                if (file.getMimeType() != null && !file.getMimeType().isBlank()) {
                    part.setHeader("Content-Type", file.getMimeType());
                }
                mixed.addBodyPart(part);
            }
            outgoing.setContent(mixed);
            var parentRef = request.parentMailId() == null ? Optional.<ProviderMessageRepository.Link>empty()
                    : links.byMail(account.id(), request.parentMailId());
            String replyId = parentRef.map(ProviderMessageRepository.Link::internetMessageId).orElse(null);
            if (replyId != null) {
                outgoing.setHeader("In-Reply-To", replyId);
                outgoing.setHeader("References", replyId);
            }
            outgoing.saveChanges();
            entry(account, message.getId(), "SENT", true, false, now);
            for (var type : List.of(Message.RecipientType.TO, Message.RecipientType.CC, Message.RecipientType.BCC)) {
                saveRecipients(message.getId(), type.toString(), outgoing.getRecipients(type), "SUBMITTED");
            }
            providerCallStarted = true;
            var submitted = provider(account).send(account, outgoing,
                    parentRef.map(ProviderMessageRepository.Link::threadKey).orElse(null));
            String internetId = MimeContent.messageId(outgoing.getMessageID());
            String remoteKey = submitted.key() == null ? "local:" + identity(account, outgoing.getMessageID()) : submitted.key();
            links.insert(account.id(), remoteKey, message.getId(), internetId, submitted.threadKey());
            provider(account).afterSend(account, message.getId(), submitted);
            accounts.bumpRevision(account.id());
            return new MailSendResponse(message.getId(), message.getMessageNo(), List.of(), List.of(),
                    Arrays.stream(outgoing.getAllRecipients()).map(MimeContent::address).toList());
        } catch (MailSendException ex) {
            throw ex;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            if (providerCallStarted) {
                throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                        "邮件提交失败或结果未知，请先检查发件箱再重试", ex);
            }
            throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                    "邮件内容或附件无效，邮件未提交", ex);
        }
    }

    private void setRecipients(MimeMessage msg, Message.RecipientType type, List<String> values) throws Exception {
        if (values == null) return;
        for (String value : values) {
            var address = new InternetAddress(value, true);
            address.validate();
            msg.addRecipient(type, address);
        }
    }

    private void saveAttachment(long user, long mail, MimeContent.File file) throws IOException {
        Path path = Files.createTempFile(storage.getStoragePath(), "provider-", ".attachment");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    try { Files.deleteIfExists(path); } catch (IOException ignored) { }
                }
            }
        });
        Files.write(path, file.data());
        var attachment = new MailAttachment();
        attachment.setMailId(mail);
        attachment.setUploaderId(user);
        attachment.setOriginalName(file.name());
        attachment.setMimeType(MimeContent.cap(file.type(), 128));
        attachment.setFileSize((long) file.data().length);
        attachment.setStoragePath(path.toString());
        attachment.setCreatedAt(LocalDateTime.now());
        attachments.insert(attachment);
    }

    private void saveRecipients(long mail, String type, Address[] addresses, String status) {
        if (addresses == null) return;
        for (Address address : addresses) {
            MailRecipient row = new MailRecipient();
            row.setMailId(mail);
            row.setRecipientType(type.toUpperCase(Locale.ROOT));
            row.setRecipientEmail(MimeContent.cap(MimeContent.address(address), 128));
            row.setDeliveryStatus(status);
            row.setCreatedAt(LocalDateTime.now());
            recipients.insert(row);
        }
    }

    private MailboxItem entry(MailProvider.Account account, long mail, String folder, boolean read,
                              boolean starred, LocalDateTime received) {
        var item = new MailboxItem();
        item.setUserId(account.userId());
        item.setMailId(mail);
        item.setAccountId(account.id());
        item.setAccountEmail(account.email());
        item.setFolder(folder);
        item.setReadFlag(read);
        item.setStarFlag(starred);
        item.setDeletedFlag(false);
        item.setPriority("NORMAL");
        item.setReceivedAt(received);
        item.setUpdatedAt(LocalDateTime.now());
        items.insert(item);
        return item;
    }

    private MailProvider provider(MailProvider.Account account) {
        if ("NATIVE".equals(account.provider())) return nativeMail;
        return gmail.type().equals(account.provider()) ? gmail : imap;
    }

    private String identity(MailProvider.Account account, String source) {
        String namespace;
        if (account.settings() != null) {
            namespace = account.settings().toString();
        } else {
            try { namespace = imap.settings(account).toString(); }
            catch (RuntimeException ex) { namespace = ""; }
        }
        return identity(account.id() + ":" + namespace + ":" + source);
    }

    private static String identity(String source) {
        try {
            return "MP-" + Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
