package com.smartmail.provider;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.service.AnalysisService;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Component
public class SmartMailProvider implements MailProvider {

    private static final ProviderCapabilities CAPABILITIES = new ProviderCapabilities(
            true,
            "Phase 1 (已启用)",
            "SmartMail 自有邮箱",
            "一键开通当前实例自有域名邮箱，支持多账户与站内即时互发",
            false,
            false,
            true,
            false,
            true,
            false,
            true,
            true
    );

    private final MailAccountMapper mailAccountMapper;
    private final MailMessageMapper mailMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailboxItemMapper mailboxMapper;
    private final MailAiResultMapper aiResultMapper;
    private final AttachmentService attachmentService;
    private final AnalysisService analysisService;
    private final UserSettingService userSettingService;
    private final CategoryService categoryService;
    private final boolean aiEnabled;

    @Autowired
    public SmartMailProvider(
            MailAccountMapper mailAccountMapper,
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailboxItemMapper mailboxMapper,
            MailAiResultMapper aiResultMapper,
            AttachmentService attachmentService,
            AnalysisService analysisService,
            UserSettingService userSettingService,
            CategoryService categoryService,
            @Value("${smartmail.ai.enabled:true}") boolean aiEnabled
    ) {
        this.mailAccountMapper = mailAccountMapper;
        this.mailMapper = mailMapper;
        this.recipientMapper = recipientMapper;
        this.mailboxMapper = mailboxMapper;
        this.aiResultMapper = aiResultMapper;
        this.attachmentService = attachmentService;
        this.analysisService = analysisService;
        this.userSettingService = userSettingService;
        this.categoryService = categoryService;
        this.aiEnabled = aiEnabled;
    }

    @Override
    public MailProviderType getProviderType() {
        return MailProviderType.SMARTMAIL;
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
        List<MailboxItem> items = mailboxMapper.listByAccountAndFolder(account.userId(), account.accountId(), folder, safeSize, offset);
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
                .sorted((left, right) -> left.getSentAt().compareTo(right.getSentAt()))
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
    public SyncResult sync(AccountRef account, SyncCursor cursor) {
        return new SyncResult("SYNCED", cursor != null ? cursor.cursorValue() : null, 0,
                "SmartMail 自有邮箱已与当前工作台保持同步", LocalDateTime.now());
    }

    @Override
    @Transactional
    public SendResult sendMessage(AccountRef account, MailDraft draft) {
        LocalDateTime now = LocalDateTime.now();
        Long threadId = resolveThreadId(account.userId(), draft.parentMailId());

        String messageNo = "SM-" + UUID.randomUUID();
        MailMessage message = new MailMessage();
        message.setMessageNo(messageNo);
        message.setAccountId(account.accountId());
        message.setProviderType(MailProviderType.SMARTMAIL.name());
        message.setProviderMessageId(messageNo);
        message.setSenderId(account.userId());
        message.setSenderEmail(account.emailAddress());
        message.setSubject(draft.subject().trim());
        message.setContentText(draft.contentText());
        message.setContentHtml(draft.contentHtml());
        message.setHasAttachment(false);
        message.setParentMailId(draft.parentMailId());
        message.setThreadId(threadId);
        message.setDeliveryStatus("SUBMITTED");
        message.setCacheStatus("FULL");
        message.setSentAt(now);
        message.setCreatedAt(now);
        mailMapper.insert(message);

        if (draft.pendingAttachmentIds() != null && !draft.pendingAttachmentIds().isEmpty()) {
            attachmentService.bindToMail(message.getId(), draft.pendingAttachmentIds());
            message.setHasAttachment(true);
            mailMapper.updateById(message);
        }

        createMailboxItem(account.userId(), account.accountId(), message.getId(),
                messageNo + ":sent:" + account.accountId(), "SENT", true, now);

        Map<String, String> recipientTypes = new LinkedHashMap<>();
        addRecipients(recipientTypes, draft.to(), "TO");
        addRecipients(recipientTypes, draft.cc(), "CC");
        addRecipients(recipientTypes, draft.bcc(), "BCC");

        List<String> delivered = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Map.Entry<String, String> entry : recipientTypes.entrySet()) {
            String email = entry.getKey();
            MailAccount recipientAccount = mailAccountMapper.findActiveSmartMailByEmail(email);

            MailRecipient recipient = new MailRecipient();
            recipient.setMailId(message.getId());
            recipient.setRecipientId(recipientAccount == null ? null : recipientAccount.getUserId());
            recipient.setRecipientEmail(email);
            recipient.setRecipientType(entry.getValue());
            recipient.setDeliveryStatus(recipientAccount == null ? "FAILED" : "DELIVERED");
            recipient.setCreatedAt(now);
            recipientMapper.insert(recipient);

            if (recipientAccount != null) {
                MailboxItem item = createMailboxItem(
                        recipientAccount.getUserId(),
                        recipientAccount.getId(),
                        message.getId(),
                        messageNo + ":rcpt:" + recipientAccount.getId(),
                        "INBOX",
                        false,
                        now
                );
                if (shouldCreateAnalysisTask(recipientAccount.getUserId())) {
                    analysisService.createTask(item.getId(), message.getId(),
                            recipientAccount.getUserId(), recipientAccount.getId());
                }
                delivered.add(email);
            } else {
                failed.add(email);
            }
        }

        String finalStatus = delivered.isEmpty() ? "FAILED" : (failed.isEmpty() ? "DELIVERED" : "PARTIAL");
        message.setDeliveryStatus(finalStatus);
        mailMapper.updateById(message);
        return new SendResult(message.getId(), messageNo, finalStatus, delivered, failed);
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
        return new OperationResult(true, "SUCCEEDED", "SmartMail 状态已更新");
    }

    private Long resolveThreadId(Long userId, Long parentMailId) {
        if (parentMailId == null) {
            return null;
        }
        if (mailboxMapper.findVisibleByUserAndMail(userId, parentMailId) == null) {
            throw new BusinessException(404, "邮件不存在或无权访问");
        }
        MailMessage parentMail = mailMapper.selectById(parentMailId);
        if (parentMail == null) {
            throw new BusinessException(404, "邮件不存在或无权访问");
        }
        Long threadId = parentMail.getThreadId() != null ? parentMail.getThreadId() : parentMail.getId();
        if (parentMail.getThreadId() == null) {
            parentMail.setThreadId(threadId);
            mailMapper.updateById(parentMail);
        }
        return threadId;
    }

    private boolean shouldCreateAnalysisTask(Long recipientUserId) {
        if (!aiEnabled) {
            return false;
        }
        if (userSettingService == null) {
            return true;
        }
        return Boolean.TRUE.equals(userSettingService.ensure(recipientUserId).getAiEnabled());
    }

    private MailboxItem createMailboxItem(
            Long userId,
            Long accountId,
            Long mailId,
            String providerMessageId,
            String folder,
            boolean read,
            LocalDateTime now
    ) {
        MailboxItem item = new MailboxItem();
        item.setUserId(userId);
        item.setAccountId(accountId);
        item.setMailId(mailId);
        item.setProviderMessageId(providerMessageId);
        item.setSyncStatus("SYNCED");
        item.setFolder(folder);
        item.setReadFlag(read);
        item.setStarFlag(false);
        item.setDeletedFlag(false);
        item.setPriority("NORMAL");
        item.setReceivedAt(now);
        item.setUpdatedAt(now);
        mailboxMapper.insert(item);
        return item;
    }

    private void addRecipients(Map<String, String> recipients, List<String> emails, String type) {
        if (emails == null) {
            return;
        }
        for (String rawEmail : emails) {
            if (rawEmail == null || rawEmail.isBlank()) {
                continue;
            }
            recipients.putIfAbsent(rawEmail.trim().toLowerCase(Locale.ROOT), type);
        }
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
