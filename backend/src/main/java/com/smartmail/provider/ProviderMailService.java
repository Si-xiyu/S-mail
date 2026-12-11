package com.smartmail.provider;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.analysis.service.AnalysisService;
import com.smartmail.attachment.config.AttachmentStorageConfig;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.entity.PendingAttachment;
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
import com.smartmail.trigger.AgentTriggerEvent;
import com.smartmail.user.service.UserSettingService;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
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
    private final NativeSendMutex sendMutex;
    private final ApplicationEventPublisher events;
    private final Set<Long> syncing = ConcurrentHashMap.newKeySet();

    ProviderMailService(AccountRepository accounts, ProviderMessageRepository links, GmailProvider gmail,
                        ImapSmtpProvider imap, NativeMailProvider nativeMail, NativeMailboxRepository nativeMailboxes,
                        NativeMailboxGuard nativeGuard,
                        MailMessageMapper messages, MailboxItemMapper items, MailRecipientMapper recipients,
                        MailAttachmentMapper attachments, AttachmentStorageConfig storage, AttachmentService attachmentService,
                        AnalysisService analysis, UserSettingService settings, TransactionTemplate tx,
                        @Value("${smartmail.ai.enabled:true}") boolean ai, NativeSendMutex sendMutex,
                        ApplicationEventPublisher events) {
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
        this.sendMutex = sendMutex;
        this.events = events;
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
        if ("INBOX".equals(change.folder())) {
            // 事务提交后才通知触发引擎；回滚或重复同步不会唤醒 Bot 或外部 Agent。
            events.publishEvent(AgentTriggerEvent.mail(
                    account.userId(), account.id(), account.email(),
                    entry.getId(), message.getId(), message.getSubject(), message.getSenderEmail(),
                    change.folder(), when));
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
                if (account.secret() != null && link.isPresent()) {
                    if (link.get().remoteKey().startsWith("local:")) {
                        throw new BusinessException(400, "邮件尚未同步到外部邮箱");
                    }
                    try {
                        provider(account).updateFlags(account, link.get().remoteKey(), read, starred);
                    } catch (Exception ex) {
                        throw new BusinessException(400, "远端邮件状态更新失败，请同步后重试");
                    }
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
        return Optional.of(send(requireSendableAccount(user, id), request));
    }

    /** Agent 发信使用显式账户和邮箱 ID，不依赖 Web 会话。 */
    public MailSendResponse sendForUser(long userId, long accountId, SendMailRequest request) {
        MailSendResponse response = send(requireSendableAccount(userId, accountId), request);
        if (response == null) throw new BusinessException(400, "邮件提交失败或结果未知");
        return response;
    }

    /**
     * 发信前的账号校验只占一个短事务：状态检查与行锁在进入网络提交前释放，
     * 避免单连接池（SQLite）在 REQUIRES_NEW 等待第二条连接时死锁。
     * 提交幂等仍由原生 submission 意图与 Idempotency-Key 保证。
     */
    private MailProvider.Account requireSendableAccount(long user, long accountId) {
        return tx.execute(status -> {
            var account = accounts.require(user, accountId, true);
            if ("NATIVE".equals(account.provider())) {
                nativeGuard.requireActiveIfNative(account.id());
            } else if (account.secret() == null) {
                throw new BusinessException(400, "发件账号已断开，请先连接");
            }
            return account;
        });
    }

    /** 读取已连接邮箱的当前地址，用于确认 Agent Key 的绑定身份没有变化。 */
    public String mailboxEmail(long userId, long accountId) {
        return accounts.require(userId, accountId, false).email();
    }

    /**
     * 按 Provider 行为选择事务策略：连接邮箱（Gmail/IMAP）保持原有的单事务发信；
     * 原生邮箱把意图、网络投递和本地落地拆开，避免单连接池等待第二条连接。
     */
    private MailSendResponse send(MailProvider.Account account, SendMailRequest request) {
        return "NATIVE".equals(account.provider())
                ? sendNative(account, request)
                : sendConnected(account, request);
    }

    /**
     * 连接邮箱沿用原行为：本地邮件、附件绑定、Provider 提交与映射写入在同一个事务内完成。
     * 任何失败整体回滚；重复附件会在提交上游前被拒绝。
     */
    private MailSendResponse sendConnected(MailProvider.Account account, SendMailRequest request) {
        boolean[] providerCallStarted = {false};
        try {
            return tx.execute(status -> {
                // 连接邮箱沿用旧行为：在发信事务内锁定并重新读取最新账号，避免使用事务外快照。
                var current = accounts.require(account.userId(), account.id(), true);
                if (current.secret() == null) {
                    throw new BusinessException(400, "发件账号已断开，请先连接");
                }
                LocalDateTime now = LocalDateTime.now();
                Long parentThreadId = parentThreadId(request);
                ProviderMessageRepository.Link parentRef = parentLink(current, request);
                MimeMessage outgoing = uncheckedMailCall(() -> compose(current, request, parentRef));
                MailMessage message = insertLocalMessage(current, request, now, parentThreadId);
                attachmentService.bindPendingAttachments(current.userId(), message.getId(), request.pendingAttachmentIds());
                insertSentEntry(current, message, outgoing, now);
                providerCallStarted[0] = true;
                MailProvider.Submission submitted = uncheckedMailCall(() -> provider(current).send(current, outgoing,
                        parentRef == null ? null : parentRef.threadKey()));
                insertProviderLink(current, message, outgoing, submitted);
                accounts.bumpRevision(current.id());
                return responseFor(message, outgoing);
            });
        } catch (MailSendException ex) {
            throw ex;
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            if (providerCallStarted[0]) {
                throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                        "邮件提交失败或结果未知，请先检查发件箱再重试", cause);
            }
            throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                    "邮件内容或附件无效，邮件未提交", cause);
        }
    }

    /**
     * 原生邮箱：按账号有界互斥覆盖「占用附件 → 远端提交 → 本地落地」全流程。
     * 同一账号在单 Core 内不会在 findReusable 与落地之间交错。
     */
    private MailSendResponse sendNative(MailProvider.Account account, SendMailRequest request) {
        return sendMutex.withAccount(account.id(), () -> doSendNative(account, request));
    }

    /**
     * 原生邮箱发送主体：先原子占用附件并在远程前重验生命周期；submission 意图由
     * NativeMailProvider 的独立事务先落库，网络提交不持有本地事务；成功后本地落地在
     * 一个短事务内完成，并按已存在的 Provider 映射对账，避免同一意图重复落地。
     */
    private MailSendResponse doSendNative(MailProvider.Account account, SendMailRequest request) {
        // 拿到互斥后再取一次账号快照，作为本地落地时 revision 校验的基准；
        // 前一个同账号发送可能已经 bumpRevision，不能用进入互斥前的旧快照。
        var current = accounts.require(account.userId(), account.id(), false);
        if (!"NATIVE".equals(current.provider())) {
            throw new BusinessException(409, "邮箱类型已变化，请刷新后重试");
        }
        List<PendingAttachment> claimed = attachmentService.claimForSend(
                current.userId(), request.pendingAttachmentIds());
        try {
            // 占用附件后、远程提交前再验一次邮箱生命周期，缩小删除/重建与投递的窗口。
            nativeGuard.requireActiveIfNative(current.id());
            LocalDateTime now = LocalDateTime.now();
            Long parentThreadId = parentThreadId(request);
            ProviderMessageRepository.Link parentRef = parentLink(current, request);
            MimeMessage outgoing;
            try {
                outgoing = compose(current, request, parentRef, claimed);
            } catch (BusinessException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                        "邮件内容或附件无效，邮件未提交", ex);
            }
            MailProvider.Submission submitted;
            try {
                submitted = provider(current).send(current, outgoing,
                        parentRef == null ? null : parentRef.threadKey());
            } catch (BusinessException ex) {
                throw ex;
            } catch (Exception ex) {
                log.warn("原生发信提交异常", ex);
                throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                        "邮件提交失败或结果未知，请先检查发件箱再重试", ex);
            }
            try {
                return persistNative(current, request, outgoing, now, submitted, parentThreadId);
            } catch (BusinessException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                        "邮件已提交，但本地记录失败，请先检查发件箱再重试", ex);
            }
        } catch (RuntimeException ex) {
            // 远程前失败或远程后本地落地失败都释放占用，允许同一意图/附件重试。
            attachmentService.releaseClaims(current.userId(), request.pendingAttachmentIds());
            throw ex;
        }
    }

    /** 原生发信的本地落地：锁账号/邮箱并重验 ACTIVE/revision，按远端映射对账后写本地数据。 */
    private MailSendResponse persistNative(MailProvider.Account account, SendMailRequest request, MimeMessage outgoing,
                                           LocalDateTime now, MailProvider.Submission submitted, Long parentThreadId) {
        return tx.execute(status -> {
            // 远端提交期间可能发生删除/重建/并发同步：在落地短事务内锁定并重读最新状态。
            var current = accounts.require(account.userId(), account.id(), true);
            if (!"NATIVE".equals(current.provider())) {
                throw new BusinessException(409, "邮箱类型已变化，请刷新后重试");
            }
            if (current.revision() != account.revision()) {
                throw new BusinessException(409, "邮箱状态已变化，请刷新后重试");
            }
            String nativeStatus = nativeMailboxes.lockRow(account.id());
            if (!"ACTIVE".equals(nativeStatus)) {
                throw new BusinessException(409, "原生邮箱已关闭或正在删除");
            }

            String internetId = MimeContent.messageId(messageIdOf(outgoing));
            String remoteKey = submitted.key() == null
                    ? "local:" + identity(current, messageIdOf(outgoing))
                    : submitted.key();
            var existing = links.byKey(current.id(), remoteKey);
            if (existing.isPresent()) {
                // 同一 submission 已经落地：释放本次多余的附件占用，返回既有本地邮件。
                attachmentService.releaseClaims(current.userId(), request.pendingAttachmentIds());
                MailMessage message = messages.selectById(existing.get().mailId());
                if (message == null) {
                    throw new BusinessException(500, "本地邮件映射不一致，请检查发件箱");
                }
                return responseFor(message, outgoing);
            }
            MailMessage message = insertLocalMessage(current, request, now, parentThreadId);
            attachmentService.bindClaimedAttachments(current.userId(), message.getId(),
                    request.pendingAttachmentIds());
            insertSentEntry(current, message, outgoing, now);
            links.insert(current.id(), remoteKey, message.getId(), internetId, submitted.threadKey());
            provider(current).afterSend(current, message.getId(), submitted);
            accounts.bumpRevision(current.id());
            return responseFor(message, outgoing);
        });
    }

    /** 仅组装 MIME 并校验待绑定附件，不写本地库。 */
    private MimeMessage compose(MailProvider.Account account, SendMailRequest request,
                                ProviderMessageRepository.Link parentRef) throws Exception {
        return compose(account, request, parentRef,
                attachmentService.requirePendingForUser(account.userId(), request.pendingAttachmentIds()));
    }

    private MimeMessage compose(MailProvider.Account account, SendMailRequest request,
                                ProviderMessageRepository.Link parentRef, List<PendingAttachment> pending) throws Exception {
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
        for (var file : pending) {
            var part = new MimeBodyPart();
            part.attachFile(file.getStoragePath());
            part.setFileName(file.getOriginalName());
            if (file.getMimeType() != null && !file.getMimeType().isBlank()) {
                part.setHeader("Content-Type", file.getMimeType());
            }
            mixed.addBodyPart(part);
        }
        outgoing.setContent(mixed);
        String replyId = parentRef == null ? null : parentRef.internetMessageId();
        if (replyId != null) {
            outgoing.setHeader("In-Reply-To", replyId);
            outgoing.setHeader("References", replyId);
        }
        outgoing.saveChanges();
        return outgoing;
    }

    private Long parentThreadId(SendMailRequest request) {
        if (request.parentMailId() == null) {
            return null;
        }
        var parent = messages.selectById(request.parentMailId());
        if (parent == null) {
            throw new BusinessException(404, "原邮件不存在");
        }
        return parent.getThreadId() == null ? parent.getId() : parent.getThreadId();
    }

    private ProviderMessageRepository.Link parentLink(MailProvider.Account account, SendMailRequest request) {
        return request.parentMailId() == null
                ? null : links.byMail(account.id(), request.parentMailId()).orElse(null);
    }

    private MailMessage insertLocalMessage(MailProvider.Account account, SendMailRequest request,
                                           LocalDateTime now, Long parentThreadId) {
        MailMessage message = new MailMessage();
        message.setSenderId(account.userId());
        message.setSenderEmail(account.email());
        message.setMessageNo("SM-" + UUID.randomUUID());
        message.setSubject(request.subject());
        message.setContentText(request.contentText());
        message.setContentHtml(request.contentHtml());
        message.setHasAttachment(request.pendingAttachmentIds() != null && !request.pendingAttachmentIds().isEmpty());
        message.setParentMailId(request.parentMailId());
        message.setThreadId(parentThreadId);
        message.setSentAt(now);
        message.setCreatedAt(now);
        messages.insert(message);
        return message;
    }

    private void insertSentEntry(MailProvider.Account account, MailMessage message, MimeMessage outgoing,
                                 LocalDateTime now) {
        entry(account, message.getId(), "SENT", true, false, now);
        for (var type : List.of(Message.RecipientType.TO, Message.RecipientType.CC, Message.RecipientType.BCC)) {
            saveRecipients(message.getId(), type.toString(), recipientsOf(outgoing, type), "SUBMITTED");
        }
    }

    private void insertProviderLink(MailProvider.Account account, MailMessage message, MimeMessage outgoing,
                                    MailProvider.Submission submitted) {
        String internetId = MimeContent.messageId(messageIdOf(outgoing));
        String remoteKey = submitted.key() == null
                ? "local:" + identity(account, messageIdOf(outgoing))
                : submitted.key();
        links.insert(account.id(), remoteKey, message.getId(), internetId, submitted.threadKey());
        provider(account).afterSend(account, message.getId(), submitted);
    }

    private static MailSendResponse responseFor(MailMessage message, MimeMessage outgoing) {
        return new MailSendResponse(message.getId(), message.getMessageNo(), List.of(), List.of(),
                addressesOf(outgoing));
    }

    /** 在事务 lambda 内调用会抛受检异常的 Provider/MIME 方法，保留业务异常语义。 */
    private static <T> T uncheckedMailCall(java.util.concurrent.Callable<T> callable) {
        try {
            return callable.call();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    private static Address[] recipientsOf(MimeMessage message, Message.RecipientType type) {
        try {
            return message.getRecipients(type);
        } catch (jakarta.mail.MessagingException ex) {
            throw new IllegalStateException("无法读取邮件收件人", ex);
        }
    }

    private static String messageIdOf(MimeMessage message) {
        try {
            return message.getMessageID();
        } catch (jakarta.mail.MessagingException ex) {
            throw new IllegalStateException("无法读取邮件 Message-ID", ex);
        }
    }

    private static List<String> addressesOf(MimeMessage message) {
        try {
            return Arrays.stream(message.getAllRecipients()).map(MimeContent::address).toList();
        } catch (jakarta.mail.MessagingException ex) {
            throw new IllegalStateException("无法读取邮件收件人", ex);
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
