package com.smartmail.provider.imap;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.entity.MailAccountFolder;
import com.smartmail.account.mapper.MailAccountFolderMapper;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.account.service.CredentialCryptoService;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.service.AnalysisService;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.mail.dto.MailDetailResponse;
import com.smartmail.mail.dto.ThreadMessageResponse;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.provider.MailProvider;
import com.smartmail.provider.MailProviderType;
import com.smartmail.provider.ProviderCapabilities;
import com.smartmail.provider.model.AccountRef;
import com.smartmail.provider.model.ListMessagesQuery;
import com.smartmail.provider.model.MailDraft;
import com.smartmail.provider.model.MessagePage;
import com.smartmail.provider.model.MessageRef;
import com.smartmail.provider.model.MessageUpdate;
import com.smartmail.provider.model.OperationResult;
import com.smartmail.provider.model.SearchQuery;
import com.smartmail.provider.model.SearchResult;
import com.smartmail.provider.model.SendResult;
import com.smartmail.provider.model.SyncCursor;
import com.smartmail.provider.model.SyncResult;
import com.smartmail.provider.model.ThreadRef;
import com.smartmail.user.service.UserSettingService;
import com.smartmail.workspace.dto.MailItemBriefResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Component
public class ImapSmtpProvider implements MailProvider {

    private static final Logger log = LoggerFactory.getLogger(ImapSmtpProvider.class);

    private static final ProviderCapabilities CAPABILITIES = new ProviderCapabilities(
            true,
            "Phase 3 (已启用)",
            "QQ 邮箱 / IMAP·SMTP",
            "使用邮箱地址与授权码通过加密 IMAP/SMTP 连接 QQ 邮箱及通用外部邮箱",
            false,
            true,
            false,
            true,
            false,
            false,
            true,
            true
    );

    private static final Map<String, Integer> FOLDER_SYNC_ORDER = Map.of(
            "INBOX", 0,
            "SENT", 1,
            "JUNK", 2,
            "TRASH", 3
    );

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final MailAccountMapper mailAccountMapper;
    private final MailAccountFolderMapper folderMapper;
    private final CredentialCryptoService credentialCryptoService;
    private final ImapSmtpClient imapSmtpClient;
    private final MailMessageMapper mailMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailboxItemMapper mailboxMapper;
    private final MailAiResultMapper aiResultMapper;
    private final AttachmentService attachmentService;
    private final AnalysisService analysisService;
    private final UserSettingService userSettingService;
    private final CategoryService categoryService;
    private final boolean aiEnabled;
    private final int initialFetchLimit;
    private final boolean autoAnalyzeOnInitialSync;

    @Autowired
    public ImapSmtpProvider(
            MailAccountMapper mailAccountMapper,
            MailAccountFolderMapper folderMapper,
            CredentialCryptoService credentialCryptoService,
            ImapSmtpClient imapSmtpClient,
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailboxItemMapper mailboxMapper,
            MailAiResultMapper aiResultMapper,
            AttachmentService attachmentService,
            AnalysisService analysisService,
            UserSettingService userSettingService,
            CategoryService categoryService,
            @Value("${smartmail.ai.enabled:true}") boolean aiEnabled,
            @Value("${smartmail.sync.initial-fetch-limit:50}") int initialFetchLimit,
            @Value("${smartmail.sync.auto-analyze-on-initial-sync:false}") boolean autoAnalyzeOnInitialSync
    ) {
        this.mailAccountMapper = mailAccountMapper;
        this.folderMapper = folderMapper;
        this.credentialCryptoService = credentialCryptoService;
        this.imapSmtpClient = imapSmtpClient;
        this.mailMapper = mailMapper;
        this.recipientMapper = recipientMapper;
        this.mailboxMapper = mailboxMapper;
        this.aiResultMapper = aiResultMapper;
        this.attachmentService = attachmentService;
        this.analysisService = analysisService;
        this.userSettingService = userSettingService;
        this.categoryService = categoryService;
        this.aiEnabled = aiEnabled;
        this.initialFetchLimit = Math.max(1, initialFetchLimit);
        this.autoAnalyzeOnInitialSync = autoAnalyzeOnInitialSync;
    }

    @Override
    public MailProviderType getProviderType() {
        return MailProviderType.IMAP_SMTP;
    }

    @Override
    public ProviderCapabilities getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public MessagePage listMessages(AccountRef account, ListMessagesQuery query) {
        int safePage = Math.max(query.page(), 1);
        int safeSize = Math.min(Math.max(query.pageSize(), 1), 50);
        String folder = query.folder() == null || query.folder().isBlank()
                ? "INBOX"
                : query.folder().trim().toUpperCase(Locale.ROOT);
        long offset = (long) (safePage - 1) * safeSize;
        List<MailboxItem> items = mailboxMapper.listByAccountAndFolder(
                account.userId(), account.accountId(), folder, safeSize, offset);
        long total = mailboxMapper.countByAccountAndFolder(account.userId(), account.accountId(), folder);
        List<MessagePage.SummaryItem> summaries = items.stream()
                .map(item -> {
                    MailMessage msg = mailMapper.selectById(item.getMailId());
                    return new MessagePage.SummaryItem(
                            item.getId(),
                            item.getMailId(),
                            item.getProviderMessageId(),
                            msg != null ? msg.getSenderEmail() : "",
                            msg != null ? msg.getSubject() : "",
                            item.getFolder(),
                            Boolean.TRUE.equals(item.getReadFlag()),
                            Boolean.TRUE.equals(item.getStarFlag()),
                            item.getReceivedAt()
                    );
                })
                .toList();
        return new MessagePage(summaries, total, safePage, safeSize);
    }

    @Override
    public MailDetailResponse getMessage(MessageRef ref) {
        MailboxItem item = mailboxMapper.findVisibleByUserAndMail(ref.account().userId(), ref.mailId());
        if (item == null || (item.getAccountId() != null && !item.getAccountId().equals(ref.account().accountId()))) {
            throw new BusinessException(404, "邮件不存在或无权访问");
        }
        MailMessage message = mailMapper.selectById(item.getMailId());
        if (message == null) {
            throw new BusinessException(404, "邮件原文不存在");
        }
        boolean senderView = message.getSenderId() != null && message.getSenderId().equals(ref.account().userId());
        List<String> recipients = recipientMapper.selectList(new QueryWrapper<MailRecipient>().eq("mail_id", message.getId()))
                .stream()
                .filter(r -> senderView || !"BCC".equals(r.getRecipientType()))
                .map(MailRecipient::getRecipientEmail)
                .toList();
        List<Map<String, Object>> aiResults = aiResultMapper.listByMailAndUser(message.getId(), ref.account().userId())
                .stream()
                .map(r -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("type", r.getResultType());
                    row.put("status", r.getStatus());
                    row.put("resultJson", r.getResultJson());
                    row.put("createdAt", r.getCreatedAt());
                    return row;
                })
                .toList();
        List<MailItemBriefResponse.CategoryBrief> categories = categoryService == null
                ? List.of()
                : categoryService.listCategoriesForMail(message.getId(), ref.account().userId()).stream()
                        .map(c -> new MailItemBriefResponse.CategoryBrief(c.getId(), c.getName(), c.getColor()))
                        .toList();
        return new MailDetailResponse(
                message.getId(),
                item.getId(),
                message.getMessageNo(),
                message.getSenderEmail(),
                message.getSubject(),
                message.getContentText(),
                message.getContentHtml(),
                item.getFolder(),
                item.getReadFlag(),
                item.getStarFlag(),
                item.getPriority(),
                message.getSentAt(),
                recipients,
                aiResults,
                attachmentService.getAttachmentsForMail(message.getId()),
                categories
        );
    }

    @Override
    public List<ThreadMessageResponse> getThread(ThreadRef ref) {
        Long rootId = ref.threadId();
        if (rootId == null) {
            return List.of();
        }
        List<MailMessage> thread = new ArrayList<>(mailMapper.findByThreadId(rootId));
        MailMessage root = mailMapper.selectById(rootId);
        if (root != null && thread.stream().noneMatch(m -> m.getId().equals(rootId))) {
            thread.add(root);
        }
        return thread.stream()
                .filter(m -> mailboxMapper.findVisibleByUserAndMail(ref.account().userId(), m.getId()) != null)
                .sorted(Comparator.comparing(MailMessage::getSentAt))
                .map(m -> new ThreadMessageResponse(
                        m.getId(), m.getSenderEmail(), m.getSubject(), m.getContentText(),
                        m.getSentAt(), m.getParentMailId(), m.getThreadId()))
                .toList();
    }

    @Override
    public SearchResult searchMessages(AccountRef account, SearchQuery query) {
        String kw = query.keyword() == null || query.keyword().isBlank() ? null : "%" + query.keyword().trim() + "%";
        String folder = query.folder() == null || query.folder().isBlank() ? null : query.folder().trim().toUpperCase(Locale.ROOT);
        int safePage = Math.max(query.page(), 1);
        int safeSize = Math.min(Math.max(query.pageSize(), 1), 50);
        long offset = (long) (safePage - 1) * safeSize;
        List<Map<String, Object>> rows = mailboxMapper.searchAdvancedByAccount(
                account.userId(), account.accountId(), kw, folder, null, null, null, null, null, null, safeSize, offset);
        long total = mailboxMapper.countAdvancedByAccount(
                account.userId(), account.accountId(), kw, folder, null, null, null, null, null, null);
        List<MessagePage.SummaryItem> items = rows.stream()
                .map(row -> new MessagePage.SummaryItem(
                        toLong(col(row, "ID")),
                        toLong(col(row, "MAIL_ID")),
                        (String) col(row, "PROVIDER_MESSAGE_ID"),
                        (String) col(row, "SENDER_EMAIL"),
                        (String) col(row, "SUBJECT"),
                        (String) col(row, "FOLDER"),
                        Boolean.TRUE.equals(toBool(col(row, "READ_FLAG"))),
                        Boolean.TRUE.equals(toBool(col(row, "STAR_FLAG"))),
                        toLocalDateTime(col(row, "RECEIVED_AT"))
                ))
                .toList();
        return new SearchResult(items, total);
    }

    @Override
    public SyncResult sync(AccountRef accountRef, SyncCursor cursor) {
        MailAccount account = requireActiveAccount(accountRef.accountId());
        ImapSmtpCredentials creds = decryptCredentials(account);

        List<ImapSmtpClient.RemoteFolderInfo> discovered;
        try {
            discovered = imapSmtpClient.discoverFolders(creds);
        } catch (ImapAuthFailedException authEx) {
            markAuthExpired(account, authEx.getMessage());
            throw new BusinessException(401, authEx.getMessage());
        }

        List<ImapSmtpClient.RemoteFolderInfo> syncTargets = discovered.stream()
                .filter(f -> FOLDER_SYNC_ORDER.containsKey(f.localFolder()))
                .sorted(Comparator.comparingInt(f -> FOLDER_SYNC_ORDER.getOrDefault(f.localFolder(), 99)))
                .toList();

        int totalFetched = 0;
        List<String> cursorParts = new ArrayList<>();
        StringBuilder folderErrors = new StringBuilder();

        for (ImapSmtpClient.RemoteFolderInfo target : syncTargets) {
            MailAccountFolder folderState = folderMapper.findByAccountAndRemoteName(
                    account.getId(), target.remoteName());
            Long savedUidValidity = folderState != null ? folderState.getUidValidity() : null;
            long savedLastUid = folderState != null && folderState.getLastUid() != null ? folderState.getLastUid() : 0L;
            boolean isInitial = folderState == null || savedUidValidity == null || savedLastUid <= 0;

            try {
                ImapSmtpClient.FolderFetchResult fetch = imapSmtpClient.fetchFolderIncremental(
                        creds, target.remoteName(), target.localFolder(),
                        savedUidValidity, savedLastUid, initialFetchLimit);

                int newlyInserted = persistFetchedMessages(
                        account, fetch, isInitial || fetch.resetOccurred());
                totalFetched += newlyInserted;

                upsertFolderState(account, folderState, target.remoteName(), target.localFolder(),
                        fetch.uidValidity(), fetch.highestUid(), fetch.messageCount(),
                        fetch.unreadCount(), "SYNCED", null);

                cursorParts.add(target.remoteName() + ":" + fetch.uidValidity() + ":" + fetch.highestUid());
            } catch (ImapAuthFailedException authEx) {
                markAuthExpired(account, authEx.getMessage());
                throw new BusinessException(401, authEx.getMessage());
            } catch (Exception ex) {
                log.warn("Folder sync failed accountId={} folder={}: {}",
                        account.getId(), target.remoteName(), ex.getMessage());
                upsertFolderState(account, folderState, target.remoteName(), target.localFolder(),
                        savedUidValidity, savedLastUid, target.messageCount(),
                        target.unreadCount(), "ERROR", truncate(ex.getMessage(), 480));
                if (folderErrors.length() > 0) {
                    folderErrors.append("; ");
                }
                folderErrors.append(target.remoteName()).append(": ").append(ex.getMessage());
            }
        }

        LocalDateTime now = LocalDateTime.now();
        String nextCursor = String.join("|", cursorParts);
        if (folderErrors.length() > 0 && syncTargets.size() == 1) {
            throw new BusinessException(502, folderErrors.toString());
        }
        String status = folderErrors.length() > 0 ? "PARTIAL" : "SYNCED";
        String summaryMsg = totalFetched > 0
                ? "已从 " + creds.emailAddress() + " 同步 " + totalFetched + " 封新邮件"
                : creds.emailAddress() + " 暂无新邮件";
        if (folderErrors.length() > 0) {
            summaryMsg += "（部分文件夹同步失败：" + folderErrors + "）";
        }
        return new SyncResult(status, nextCursor, totalFetched, summaryMsg, now);
    }

    @Override
    @Transactional
    public SendResult sendMessage(AccountRef accountRef, MailDraft draft) {
        MailAccount account = requireActiveAccount(accountRef.accountId());
        ImapSmtpCredentials creds = decryptCredentials(account);
        LocalDateTime now = LocalDateTime.now();

        String inReplyTo = null;
        String references = null;
        Long threadId = null;
        if (draft.parentMailId() != null) {
            if (mailboxMapper.findVisibleByUserAndMail(account.getUserId(), draft.parentMailId()) == null) {
                throw new BusinessException(404, "回复的原邮件不存在或无权访问");
            }
            MailMessage parent = mailMapper.selectById(draft.parentMailId());
            if (parent == null) {
                throw new BusinessException(404, "回复的原邮件不存在");
            }
            threadId = parent.getThreadId() != null ? parent.getThreadId() : parent.getId();
            if (parent.getThreadId() == null) {
                parent.setThreadId(threadId);
                mailMapper.updateById(parent);
            }
            inReplyTo = parent.getRfcMessageId();
            references = parent.getRfcMessageId();
        }

        String messageNo = "IMAP-" + UUID.randomUUID();
        MailMessage message = new MailMessage();
        message.setMessageNo(messageNo);
        message.setAccountId(account.getId());
        message.setProviderType(MailProviderType.IMAP_SMTP.name());
        message.setSenderId(account.getUserId());
        message.setSenderEmail(account.getEmailAddress());
        message.setSubject(draft.subject().trim());
        message.setContentText(draft.contentText());
        message.setContentHtml(draft.contentHtml());
        message.setHasAttachment(false);
        message.setParentMailId(draft.parentMailId());
        message.setThreadId(threadId);
        message.setDeliveryStatus("QUEUED");
        message.setCacheStatus("FULL");
        message.setSentAt(now);
        message.setCreatedAt(now);
        mailMapper.insert(message);

        List<ImapSmtpClient.OutgoingAttachment> outgoingAttachments = new ArrayList<>();
        if (draft.pendingAttachmentIds() != null && !draft.pendingAttachmentIds().isEmpty()) {
            attachmentService.bindPendingAttachments(account.getUserId(), message.getId(), draft.pendingAttachmentIds());
            List<MailAttachment> bound = attachmentService.getRawAttachmentsForMail(message.getId());
            for (MailAttachment att : bound) {
                outgoingAttachments.add(new ImapSmtpClient.OutgoingAttachment(
                        att.getOriginalName(),
                        att.getMimeType(),
                        Path.of(att.getStoragePath())
                ));
            }
            if (!bound.isEmpty()) {
                message.setHasAttachment(true);
            }
        }

        List<String> to = normalizeEmails(draft.to());
        List<String> cc = normalizeEmails(draft.cc());
        List<String> bcc = normalizeEmails(draft.bcc());

        String rfcMessageId;
        try {
            rfcMessageId = imapSmtpClient.sendMessage(
                    creds,
                    new ImapSmtpClient.SmtpOutgoingMessage(
                            account.getEmailAddress(),
                            account.getDisplayName(),
                            to,
                            cc,
                            bcc,
                            draft.subject().trim(),
                            draft.contentText(),
                            draft.contentHtml(),
                            inReplyTo,
                            references,
                            outgoingAttachments
                    )
            );
        } catch (ImapAuthFailedException authEx) {
            message.setDeliveryStatus("FAILED");
            mailMapper.updateById(message);
            markAuthExpired(account, authEx.getMessage());
            throw new BusinessException(401, authEx.getMessage());
        } catch (RuntimeException ex) {
            message.setDeliveryStatus("FAILED");
            mailMapper.updateById(message);
            throw ex;
        }

        message.setRfcMessageId(rfcMessageId);
        message.setProviderMessageId(rfcMessageId);
        message.setDeliveryStatus("SUBMITTED");
        mailMapper.updateById(message);

        List<String> submitted = new ArrayList<>();
        saveRecipients(message.getId(), to, "TO", now, submitted);
        saveRecipients(message.getId(), cc, "CC", now, submitted);
        saveRecipients(message.getId(), bcc, "BCC", now, submitted);

        MailboxItem sentItem = new MailboxItem();
        sentItem.setUserId(account.getUserId());
        sentItem.setAccountId(account.getId());
        sentItem.setMailId(message.getId());
        sentItem.setProviderMessageId("smtp-sent:" + rfcMessageId);
        sentItem.setSyncStatus("SYNCED");
        sentItem.setFolder("SENT");
        sentItem.setReadFlag(true);
        sentItem.setStarFlag(false);
        sentItem.setDeletedFlag(false);
        sentItem.setPriority("NORMAL");
        sentItem.setReceivedAt(now);
        sentItem.setUpdatedAt(now);
        mailboxMapper.insert(sentItem);

        return new SendResult(message.getId(), messageNo, "SUBMITTED", submitted, List.of());
    }

    @Override
    public OperationResult updateMessage(MessageRef ref, MessageUpdate update) {
        MailboxItem item = mailboxMapper.selectById(ref.itemId());
        if (item == null || !ref.account().userId().equals(item.getUserId()) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮箱条目不存在");
        }
        if (update.read() != null) {
            item.setReadFlag(update.read());
        }
        if (update.starred() != null) {
            item.setStarFlag(update.starred());
        }
        if (update.folder() != null && !update.folder().isBlank()) {
            item.setFolder(update.folder().trim().toUpperCase(Locale.ROOT));
        }
        if (Boolean.TRUE.equals(update.deleted())) {
            item.setDeletedFlag(true);
        }
        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);

        // Best-effort remote IMAP flag sync when providerMessageId encodes folder:uidValidity:uid
        RemoteUidLocation loc = parseUidLocation(item.getProviderMessageId(), item.getProviderFolderId());
        if (loc != null) {
            try {
                MailAccount account = requireActiveAccount(ref.account().accountId());
                ImapSmtpCredentials creds = decryptCredentials(account);
                imapSmtpClient.updateFlags(creds, loc.remoteFolder(), loc.uid(),
                        update.read(), update.starred(), update.deleted());
            } catch (Exception ex) {
                log.warn("Remote IMAP flag update skipped itemId={}: {}", item.getId(), ex.getMessage());
            }
        }
        return new OperationResult(true, "SUCCEEDED", "IMAP 状态已更新");
    }

    private int persistFetchedMessages(
            MailAccount account,
            ImapSmtpClient.FolderFetchResult fetch,
            boolean isInitialBatch
    ) {
        int inserted = 0;
        for (MimeContentParser.ParsedMimeMessage parsed : fetch.messages()) {
            String providerMsgId = fetch.remoteFolderName() + ":" + fetch.uidValidity() + ":" + parsed.uid();
            if (mailboxMapper.findByAccountAndProviderMessageId(account.getId(), providerMsgId) != null) {
                continue;
            }

            // Reconcile QQ auto-saved Sent Messages with locally submitted SENT item via RFC Message-ID
            if (parsed.rfcMessageId() != null) {
                MailMessage existingByRfc = mailMapper.findByAccountAndRfcMessageId(account.getId(), parsed.rfcMessageId());
                if (existingByRfc != null) {
                    MailboxItem existingItem = mailboxMapper.findByAccountAndMailId(account.getId(), existingByRfc.getId());
                    if (existingItem != null && existingItem.getFolder().equals(fetch.localFolder())) {
                        if (existingItem.getProviderMessageId() != null
                                && existingItem.getProviderMessageId().startsWith("smtp-sent:")) {
                            existingItem.setProviderMessageId(providerMsgId);
                            existingItem.setProviderFolderId(fetch.remoteFolderName());
                            existingItem.setUpdatedAt(LocalDateTime.now());
                            mailboxMapper.updateById(existingItem);
                        }
                        continue;
                    }
                }
            }

            MailMessage parent = resolveParentByHeaders(account.getUserId(), parsed);
            Long parentMailId = parent != null ? parent.getId() : null;
            Long threadId = parent != null
                    ? (parent.getThreadId() != null ? parent.getThreadId() : parent.getId())
                    : null;

            LocalDateTime now = LocalDateTime.now();
            MailMessage msg = new MailMessage();
            msg.setMessageNo("IMAP-" + UUID.randomUUID());
            msg.setAccountId(account.getId());
            msg.setProviderType(MailProviderType.IMAP_SMTP.name());
            msg.setProviderMessageId(providerMsgId);
            msg.setRfcMessageId(parsed.rfcMessageId());
            msg.setSenderId(null);
            msg.setSenderEmail(parsed.senderEmail());
            msg.setSubject(parsed.subject());
            msg.setContentText(parsed.contentText());
            msg.setContentHtml(parsed.contentHtml());
            msg.setHasAttachment(parsed.attachments() != null && !parsed.attachments().isEmpty());
            msg.setParentMailId(parentMailId);
            msg.setThreadId(threadId);
            msg.setDeliveryStatus("DELIVERED");
            msg.setCacheStatus("FULL");
            msg.setSentAt(parsed.sentAt() != null ? parsed.sentAt() : now);
            msg.setCreatedAt(now);
            mailMapper.insert(msg);

            for (String rcpt : parsed.to()) {
                insertRecipient(msg.getId(), rcpt, "TO", now);
            }
            for (String rcpt : parsed.cc()) {
                insertRecipient(msg.getId(), rcpt, "CC", now);
            }

            boolean savedAnyAttachment = false;
            if (parsed.attachments() != null) {
                for (MimeContentParser.ParsedAttachment att : parsed.attachments()) {
                    try {
                        if (attachmentService.saveImportedAttachment(
                                account.getUserId(), msg.getId(), att.filename(), att.mimeType(), att.data()) != null) {
                            savedAnyAttachment = true;
                        }
                    } catch (Exception attEx) {
                        log.warn("Skipped imported attachment '{}' on mailId={}: {}",
                                att.filename(), msg.getId(), attEx.getMessage());
                    }
                }
            }
            if (savedAnyAttachment != Boolean.TRUE.equals(msg.getHasAttachment())) {
                msg.setHasAttachment(savedAnyAttachment);
                mailMapper.updateById(msg);
            }

            MailboxItem item = new MailboxItem();
            item.setUserId(account.getUserId());
            item.setAccountId(account.getId());
            item.setMailId(msg.getId());
            item.setProviderMessageId(providerMsgId);
            item.setProviderFolderId(fetch.remoteFolderName());
            item.setSyncStatus("SYNCED");
            item.setFolder(fetch.localFolder());
            item.setReadFlag(parsed.read());
            item.setStarFlag(parsed.starred());
            item.setDeletedFlag(false);
            item.setPriority("NORMAL");
            item.setReceivedAt(parsed.receivedAt() != null ? parsed.receivedAt() : now);
            item.setUpdatedAt(now);
            mailboxMapper.insert(item);
            inserted++;

            if ("INBOX".equals(fetch.localFolder())
                    && (!isInitialBatch || autoAnalyzeOnInitialSync)
                    && shouldCreateAnalysisTask(account.getUserId())) {
                analysisService.createTask(item.getId(), msg.getId(), account.getUserId(), account.getId());
            }
        }
        return inserted;
    }

    private MailMessage resolveParentByHeaders(Long userId, MimeContentParser.ParsedMimeMessage parsed) {
        if (parsed.inReplyTo() != null) {
            MailMessage hit = mailMapper.findVisibleByUserAndRfcMessageId(userId, parsed.inReplyTo());
            if (hit != null) {
                return hit;
            }
        }
        if (parsed.references() != null && !parsed.references().isEmpty()) {
            for (int i = parsed.references().size() - 1; i >= 0; i--) {
                MailMessage hit = mailMapper.findVisibleByUserAndRfcMessageId(userId, parsed.references().get(i));
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private void upsertFolderState(
            MailAccount account,
            MailAccountFolder existing,
            String remoteName,
            String localFolder,
            long uidValidity,
            long highestUid,
            int messageCount,
            int unreadCount,
            String syncStatus,
            String lastError
    ) {
        LocalDateTime now = LocalDateTime.now();
        if (existing == null) {
            MailAccountFolder created = new MailAccountFolder();
            created.setAccountId(account.getId());
            created.setUserId(account.getUserId());
            created.setRemoteFolderName(remoteName);
            created.setLocalFolder(localFolder);
            created.setUidValidity(uidValidity);
            created.setLastUid(highestUid);
            created.setMessageCount(messageCount);
            created.setUnreadCount(unreadCount);
            created.setSyncStatus(syncStatus);
            created.setLastSyncedAt(now);
            created.setLastError(lastError);
            created.setCreatedAt(now);
            created.setUpdatedAt(now);
            folderMapper.insert(created);
        } else {
            existing.setLocalFolder(localFolder);
            existing.setUidValidity(uidValidity);
            existing.setLastUid(highestUid);
            existing.setMessageCount(messageCount);
            existing.setUnreadCount(unreadCount);
            existing.setSyncStatus(syncStatus);
            existing.setLastSyncedAt(now);
            existing.setLastError(lastError);
            existing.setUpdatedAt(now);
            folderMapper.updateById(existing);
        }
    }

    private MailAccount requireActiveAccount(Long accountId) {
        MailAccount account = mailAccountMapper.selectById(accountId);
        if (account == null || !"ACTIVE".equals(account.getStatus())) {
            throw new BusinessException(400, "邮箱账户未连接或授权已失效");
        }
        return account;
    }

    private ImapSmtpCredentials decryptCredentials(MailAccount account) {
        String plainJson = credentialCryptoService.decrypt(account.getCredentialsEncrypted());
        if (plainJson == null || plainJson.isBlank()) {
            throw new BusinessException(400, "邮箱凭据缺失，请重新连接邮箱账户");
        }
        try {
            return OBJECT_MAPPER.readValue(plainJson, ImapSmtpCredentials.class);
        } catch (Exception ex) {
            throw new BusinessException(500, "解析邮箱凭据失败，请重新连接邮箱");
        }
    }

    private void markAuthExpired(MailAccount account, String reason) {
        account.setStatus("AUTH_EXPIRED");
        account.setSyncStatus("ERROR");
        account.setLastError(truncate(reason, 480));
        account.setUpdatedAt(LocalDateTime.now());
        mailAccountMapper.updateById(account);
    }

    private boolean shouldCreateAnalysisTask(Long userId) {
        if (!aiEnabled) {
            return false;
        }
        if (userSettingService == null) {
            return true;
        }
        return Boolean.TRUE.equals(userSettingService.ensure(userId).getAiEnabled());
    }

    private void saveRecipients(Long mailId, List<String> emails, String type, LocalDateTime now, List<String> out) {
        for (String email : emails) {
            insertRecipient(mailId, email, type, now);
            out.add(email);
        }
    }

    private void insertRecipient(Long mailId, String email, String type, LocalDateTime now) {
        MailRecipient r = new MailRecipient();
        r.setMailId(mailId);
        r.setRecipientId(null);
        r.setRecipientEmail(email);
        r.setRecipientType(type);
        r.setDeliveryStatus("SUBMITTED");
        r.setCreatedAt(now);
        recipientMapper.insert(r);
    }

    private List<String> normalizeEmails(List<String> emails) {
        if (emails == null) {
            return List.of();
        }
        return emails.stream()
                .filter(e -> e != null && !e.isBlank())
                .map(e -> e.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    private record RemoteUidLocation(String remoteFolder, long uid) {}

    private RemoteUidLocation parseUidLocation(String providerMessageId, String providerFolderId) {
        if (providerMessageId == null || providerMessageId.isBlank() || providerMessageId.startsWith("smtp-sent:")) {
            return null;
        }
        int lastColon = providerMessageId.lastIndexOf(':');
        if (lastColon <= 0 || lastColon == providerMessageId.length() - 1) {
            return null;
        }
        int prevColon = providerMessageId.lastIndexOf(':', lastColon - 1);
        if (prevColon <= 0) {
            return null;
        }
        try {
            long uid = Long.parseLong(providerMessageId.substring(lastColon + 1));
            String folder = (providerFolderId != null && !providerFolderId.isBlank())
                    ? providerFolderId
                    : providerMessageId.substring(0, prevColon);
            return new RemoteUidLocation(folder, uid);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return null;
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }

    private Object col(Map<String, Object> row, String name) {
        if (row.containsKey(name)) {
            return row.get(name);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private Long toLong(Object val) {
        if (val == null) return null;
        if (val instanceof Long l) return l;
        return ((Number) val).longValue();
    }

    private Boolean toBool(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean b) return b;
        return ((Number) val).intValue() != 0;
    }

    private LocalDateTime toLocalDateTime(Object val) {
        if (val == null) return null;
        if (val instanceof LocalDateTime dt) return dt;
        if (val instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        return null;
    }
}
