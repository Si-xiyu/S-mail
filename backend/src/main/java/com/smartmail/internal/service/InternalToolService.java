package com.smartmail.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.entity.MailAccountFolder;
import com.smartmail.account.mapper.MailAccountFolderMapper;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.internal.dto.InternalMailResponse;
import com.smartmail.internal.dto.InternalMailActionRequest;
import com.smartmail.internal.dto.InternalMailSearchResponse;
import com.smartmail.internal.dto.SaveAiResultRequest;
import com.smartmail.internal.dto.SetPriorityRequest;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.mailbox.service.MailboxService;
import com.smartmail.provider.model.MessageUpdate;
import com.smartmail.search.service.MailSearchRanker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class InternalToolService {
    private static final Set<String> VALID_MOVE_TARGETS = Set.of("INBOX", "JUNK", "ARCHIVE");

    private final MailMessageMapper mailMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailboxItemMapper mailboxMapper;
    private final MailAiResultMapper aiResultMapper;
    private final CategoryService categoryService;
    private final MailAccountMapper mailAccountMapper;
    private final MailAccountFolderMapper folderMapper;
    private final MailboxService mailboxService;

    public InternalToolService(
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailboxItemMapper mailboxMapper,
            MailAiResultMapper aiResultMapper,
            CategoryService categoryService
    ) {
        this(mailMapper, recipientMapper, mailboxMapper, aiResultMapper, categoryService, null, null, null);
    }

    public InternalToolService(
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailboxItemMapper mailboxMapper,
            MailAiResultMapper aiResultMapper,
            CategoryService categoryService,
            MailAccountMapper mailAccountMapper
    ) {
        this(mailMapper, recipientMapper, mailboxMapper, aiResultMapper, categoryService,
                mailAccountMapper, null, null);
    }

    @Autowired
    public InternalToolService(
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailboxItemMapper mailboxMapper,
            MailAiResultMapper aiResultMapper,
            CategoryService categoryService,
            MailAccountMapper mailAccountMapper,
            MailAccountFolderMapper folderMapper,
            MailboxService mailboxService
    ) {
        this.mailMapper = mailMapper;
        this.recipientMapper = recipientMapper;
        this.mailboxMapper = mailboxMapper;
        this.aiResultMapper = aiResultMapper;
        this.categoryService = categoryService;
        this.mailAccountMapper = mailAccountMapper;
        this.folderMapper = folderMapper;
        this.mailboxService = mailboxService;
    }

    public List<Map<String, Object>> listAccounts(Long userId) {
        if (mailAccountMapper == null) {
            return List.of();
        }
        return mailAccountMapper.listByUser(userId).stream()
                .map(acc -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("accountId", acc.getId());
                    row.put("providerType", acc.getProviderType());
                    row.put("emailAddress", acc.getEmailAddress());
                    row.put("displayName", acc.getDisplayName());
                    row.put("status", acc.getStatus());
                    return row;
                })
                .toList();
    }

    public List<Map<String, Object>> listFolders(Long userId, Long accountId) {
        if (mailAccountMapper == null || folderMapper == null) {
            return List.of();
        }
        MailAccount account = mailAccountMapper.findByIdAndUser(accountId, userId);
        if (account == null) {
            throw new BusinessException(404, "邮箱账户不存在或无权访问");
        }
        return folderMapper.listByAccount(accountId).stream()
                .map(f -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("folderId", f.getId());
                    row.put("remoteFolderName", f.getRemoteFolderName());
                    row.put("localFolder", f.getLocalFolder());
                    row.put("messageCount", f.getMessageCount());
                    row.put("unreadCount", f.getUnreadCount());
                    row.put("syncStatus", f.getSyncStatus());
                    return row;
                })
                .toList();
    }

    public List<InternalMailSearchResponse> listMessages(
            Long userId,
            Long accountId,
            String folder,
            Boolean unreadOnly,
            long limit
    ) {
        if (accountId != null && mailAccountMapper != null
                && mailAccountMapper.findByIdAndUser(accountId, userId) == null) {
            throw new BusinessException(404, "邮箱账户不存在或无权访问");
        }
        String normalizedFolder = folder == null || folder.isBlank() ? null : folder.trim().toUpperCase(Locale.ROOT);
        long safeLimit = Math.min(Math.max(limit, 1), 30);
        return mailboxMapper.listVisibleByUser(userId).stream()
                .filter(item -> accountId == null || accountId.equals(item.getAccountId()))
                .filter(item -> normalizedFolder == null || normalizedFolder.equals(item.getFolder()))
                .filter(item -> !Boolean.TRUE.equals(unreadOnly) || !Boolean.TRUE.equals(item.getReadFlag()))
                .limit(safeLimit)
                .map(this::toSearchResponse)
                .toList();
    }

    public List<Map<String, Object>> getThread(Long mailId, Long userId) {
        MailboxItem owned = mailboxMapper.findVisibleByUserAndMail(userId, mailId);
        if (owned == null) {
            throw new BusinessException(404, "邮件不存在或用户无权访问");
        }
        MailMessage requested = mailMapper.selectById(mailId);
        if (requested == null) {
            throw new BusinessException(404, "邮件不存在");
        }
        Long rootId = requested.getThreadId() != null ? requested.getThreadId() : requested.getId();
        List<MailMessage> thread = new ArrayList<>(mailMapper.findByThreadId(rootId));
        MailMessage root = mailMapper.selectById(rootId);
        if (root != null && thread.stream().noneMatch(m -> m.getId().equals(rootId))) {
            thread.add(root);
        }
        return thread.stream()
                .filter(m -> mailboxMapper.findVisibleByUserAndMail(userId, m.getId()) != null)
                .sorted(Comparator.comparing(MailMessage::getSentAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(m -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("mailId", m.getId());
                    row.put("senderEmail", m.getSenderEmail());
                    row.put("subject", m.getSubject());
                    row.put("contentText", m.getContentText());
                    row.put("sentAt", m.getSentAt() != null ? m.getSentAt().toString() : null);
                    row.put("parentMailId", m.getParentMailId());
                    return row;
                })
                .toList();
    }

    public InternalMailResponse getMail(Long mailId, Long userId) {
        MailboxItem item = mailboxMapper.findVisibleByUserAndMail(userId, mailId);
        if (item == null) {
            throw new BusinessException(404, "邮件不存在或用户无权访问");
        }
        MailMessage mail = mailMapper.selectById(mailId);
        List<String> recipients = recipientMapper.selectList(new QueryWrapper<MailRecipient>().eq("mail_id", mailId))
                .stream()
                .map(MailRecipient::getRecipientEmail)
                .toList();
        return new InternalMailResponse(
                item.getId(),
                mailId,
                userId,
                item.getFolder(),
                mail.getSenderEmail(),
                mail.getSubject(),
                mail.getContentText(),
                mail.getContentHtml(),
                item.getPriority(),
                recipients,
                item.getAccountId(),
                mail.getProviderType()
        );
    }

    public InternalMailResponse getMailContext(Long itemId, Long userId) {
        MailboxItem item = requireOwnedItem(userId, itemId);
        MailMessage mail = mailMapper.selectById(item.getMailId());
        List<String> recipients = recipientMapper.selectList(new QueryWrapper<MailRecipient>().eq("mail_id", mail.getId()))
                .stream()
                .map(MailRecipient::getRecipientEmail)
                .toList();
        return new InternalMailResponse(
                item.getId(),
                mail.getId(),
                userId,
                item.getFolder(),
                mail.getSenderEmail(),
                mail.getSubject(),
                mail.getContentText(),
                mail.getContentHtml(),
                item.getPriority(),
                recipients,
                item.getAccountId(),
                mail.getProviderType()
        );
    }

    public List<InternalMailSearchResponse> search(Long userId, String keyword, String folder, long limit) {
        return search(userId, keyword, folder, null, null, null, null, limit);
    }

    public List<InternalMailSearchResponse> search(Long userId, String keyword, String folder, Long accountId, long limit) {
        return search(userId, keyword, folder, accountId, null, null, null, limit);
    }

    public List<InternalMailSearchResponse> search(
            Long userId,
            String keyword,
            String folder,
            Long accountId,
            String sender,
            LocalDate dateFrom,
            LocalDate dateTo,
            long limit
    ) {
        String normalizedFolder = folder == null || folder.isBlank() ? null : folder.trim().toUpperCase(Locale.ROOT);
        String trimmedKeyword = keyword == null ? "" : keyword.trim();
        String senderFilter = sender == null || sender.isBlank() ? null : sender.trim().toLowerCase(Locale.ROOT);
        LocalDateTime fromDt = dateFrom == null ? null : dateFrom.atStartOfDay();
        LocalDateTime toDt = dateTo == null ? null : dateTo.plusDays(1).atStartOfDay();
        long safeLimit = Math.min(Math.max(limit, 1), 30);

        List<MailboxItem> visible = mailboxMapper.listVisibleByUser(userId).stream()
                .filter(item -> accountId == null || accountId.equals(item.getAccountId()))
                .filter(item -> normalizedFolder == null || normalizedFolder.equals(item.getFolder()))
                .filter(item -> fromDt == null || (item.getReceivedAt() != null && !item.getReceivedAt().isBefore(fromDt)))
                .filter(item -> toDt == null || (item.getReceivedAt() != null && item.getReceivedAt().isBefore(toDt)))
                .toList();
        if (visible.isEmpty()) {
            return List.of();
        }

        Set<Long> mailIds = visible.stream().map(MailboxItem::getMailId).collect(Collectors.toSet());
        Map<Long, MailMessage> mailMap = new HashMap<>();
        if (!mailIds.isEmpty()) {
            List<MailMessage> batch = mailMapper.selectBatchIds(mailIds);
            if (batch != null) {
                for (MailMessage msg : batch) {
                    mailMap.put(msg.getId(), msg);
                }
            }
        }
        Map<Long, MailAccount> accountMap = loadAccountMap(userId);

        List<MailboxItem> filtered = new ArrayList<>();
        List<MailSearchRanker.SearchCandidate> candidates = new ArrayList<>();
        for (MailboxItem item : visible) {
            MailMessage mail = mailMap.get(item.getMailId());
            if (mail == null) {
                continue;
            }
            if (senderFilter != null && !contains(mail.getSenderEmail(), senderFilter)) {
                continue;
            }
            filtered.add(item);
            candidates.add(new MailSearchRanker.SearchCandidate(
                    item.getId(),
                    mail.getSubject(),
                    mail.getSenderEmail(),
                    null,
                    mail.getContentText(),
                    item.getReceivedAt()
            ));
        }

        if (filtered.isEmpty()) {
            return List.of();
        }

        if (trimmedKeyword.isEmpty()) {
            return filtered.stream()
                    .limit(safeLimit)
                    .map(item -> {
                        MailMessage mail = mailMap.get(item.getMailId());
                        MailAccount acc = item.getAccountId() != null ? accountMap.get(item.getAccountId()) : null;
                        return toSearchResponse(item, mail, acc, 1.0, null, List.of());
                    })
                    .toList();
        }

        Map<Long, MailSearchRanker.RankedScore> scores = MailSearchRanker.scoreCandidates(trimmedKeyword, candidates, 180);
        return filtered.stream()
                .map(item -> new RankedPair(item, scores.get(item.getId())))
                .filter(pair -> pair.ranked() != null && pair.ranked().score() > 0.0)
                .sorted(Comparator.comparingDouble((RankedPair pair) -> pair.ranked().score()).reversed()
                        .thenComparing(pair -> pair.item().getReceivedAt(), Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(safeLimit)
                .map(pair -> {
                    MailboxItem item = pair.item();
                    MailMessage mail = mailMap.get(item.getMailId());
                    MailAccount acc = item.getAccountId() != null ? accountMap.get(item.getAccountId()) : null;
                    return toSearchResponse(item, mail, acc,
                            Math.round(pair.ranked().score() * 1000.0) / 1000.0,
                            pair.ranked().snippet(),
                            pair.ranked().matchedTerms());
                })
                .toList();
    }

    public void saveAiResult(SaveAiResultRequest request) {
        MailboxItem item = mailboxMapper.findVisibleByUserAndMail(request.userId(), request.mailId());
        if (item == null) {
            throw new BusinessException(404, "Mailbox item not found");
        }
        MailAiResult result = new MailAiResult();
        result.setMailId(request.mailId());
        result.setUserId(request.userId());
        result.setResultType(request.resultType());
        result.setResultJson(request.resultJson());
        result.setStatus(request.status());
        result.setCreatedAt(LocalDateTime.now());
        result.setUpdatedAt(LocalDateTime.now());
        aiResultMapper.insert(result);
    }

    public void executeAction(InternalMailActionRequest request) {
        if (request.userId() == null || request.resolvedItemId() == null || request.resolvedAction() == null) {
            throw new BusinessException(400, "userId, mailItemId and action are required");
        }
        MailboxItem item = requireOwnedItem(request.userId(), request.resolvedItemId());
        String action = request.resolvedAction().trim().toUpperCase(Locale.ROOT);
        MessageUpdate remoteUpdate = null;
        switch (action) {
            case "MARK_READ" -> {
                item.setReadFlag(true);
                remoteUpdate = new MessageUpdate(true, null, null, null);
            }
            case "MARK_UNREAD" -> {
                item.setReadFlag(false);
                remoteUpdate = new MessageUpdate(false, null, null, null);
            }
            case "SET_READ" -> {
                boolean readVal = Boolean.TRUE.equals(request.read());
                item.setReadFlag(readVal);
                remoteUpdate = new MessageUpdate(readVal, null, null, null);
            }
            case "STAR" -> {
                item.setStarFlag(true);
                remoteUpdate = new MessageUpdate(null, true, null, null);
            }
            case "UNSTAR" -> {
                item.setStarFlag(false);
                remoteUpdate = new MessageUpdate(null, false, null, null);
            }
            case "MOVE_TO_JUNK" -> {
                if ("SENT".equals(item.getFolder())) {
                    throw new BusinessException(400, "Sent items cannot be moved to junk");
                }
                item.setFolder("JUNK");
                item.setOriginalFolder(null);
            }
            case "ARCHIVE" -> {
                if ("SENT".equals(item.getFolder())) {
                    throw new BusinessException(400, "Sent items cannot be archived");
                }
                item.setFolder("ARCHIVE");
                item.setOriginalFolder(null);
            }
            case "RESTORE" -> {
                if (!"TRASH".equals(item.getFolder())) {
                    throw new BusinessException(400, "Only items in trash can be restored");
                }
                item.setFolder(item.getOriginalFolder() != null ? item.getOriginalFolder() : "INBOX");
                item.setOriginalFolder(null);
            }
            case "DELETE" -> {
                if ("TRASH".equals(item.getFolder())) {
                    item.setDeletedFlag(true);
                } else {
                    item.setOriginalFolder(item.getFolder());
                    item.setFolder("TRASH");
                }
            }
            case "DELETE_PERMANENT" -> item.setDeletedFlag(true);
            case "MOVE" -> {
                String target = request.folder() != null ? request.folder() : request.value();
                target = target == null ? "" : target.trim().toUpperCase(Locale.ROOT);
                if ("TRASH".equals(target)) {
                    item.setOriginalFolder(item.getFolder());
                    item.setFolder("TRASH");
                } else {
                    if (!VALID_MOVE_TARGETS.contains(target)) {
                        throw new BusinessException(400, "Unsupported move target");
                    }
                    if ("SENT".equals(item.getFolder())) {
                        throw new BusinessException(400, "Sent items cannot be moved");
                    }
                    item.setFolder(target);
                    item.setOriginalFolder(null);
                }
            }
            case "SET_PRIORITY" -> {
                String priority = request.priority() != null ? request.priority() : request.value();
                priority = priority == null ? "" : priority.trim().toUpperCase(Locale.ROOT);
                if (!Set.of("LOW", "NORMAL", "HIGH", "URGENT").contains(priority)) {
                    throw new BusinessException(400, "Unsupported priority");
                }
                item.setPriority(priority);
            }
            case "SET_CATEGORY" -> {
                if (request.categoryId() == null) {
                    throw new BusinessException(400, "categoryId is required");
                }
                categoryService.assignCategoryForUser(item.getMailId(), request.userId(), request.categoryId(), "AGENT");
            }
            default -> throw new BusinessException(400, "Unsupported mail action");
        }
        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);
        if (remoteUpdate != null && mailboxService != null) {
            mailboxService.propagateRemoteUpdateIfApplicable(item, remoteUpdate);
        }
    }

    public void setPriority(Long mailId, SetPriorityRequest request) {
        MailboxItem item = mailboxMapper.findVisibleByUserAndMail(request.userId(), mailId);
        if (item == null) {
            throw new BusinessException(404, "邮箱条目不存在");
        }
        item.setPriority(request.priority().trim().toUpperCase());
        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);
    }

    private MailboxItem requireOwnedItem(Long userId, Long itemId) {
        MailboxItem item = mailboxMapper.selectById(itemId);
        if (item == null || !userId.equals(item.getUserId()) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "Mailbox item not found");
        }
        return item;
    }

    private boolean matchesKeyword(MailboxItem item, String needle) {
        if (needle == null || needle.isBlank()) {
            return true;
        }
        MailMessage mail = mailMapper.selectById(item.getMailId());
        return contains(mail.getSenderEmail(), needle)
                || contains(mail.getSubject(), needle)
                || contains(mail.getContentText(), needle)
                || contains(mail.getContentHtml(), needle);
    }

    private boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private Map<Long, MailAccount> loadAccountMap(Long userId) {
        if (mailAccountMapper == null) {
            return Map.of();
        }
        List<MailAccount> accounts = mailAccountMapper.listByUser(userId);
        if (accounts == null || accounts.isEmpty()) {
            return Map.of();
        }
        Map<Long, MailAccount> map = new HashMap<>();
        for (MailAccount acc : accounts) {
            map.put(acc.getId(), acc);
        }
        return map;
    }

    private InternalMailSearchResponse toSearchResponse(MailboxItem item) {
        MailMessage mail = mailMapper.selectById(item.getMailId());
        MailAccount acc = (item.getAccountId() != null && mailAccountMapper != null)
                ? mailAccountMapper.selectById(item.getAccountId())
                : null;
        return toSearchResponse(item, mail, acc, 1.0, null, List.of());
    }

    private InternalMailSearchResponse toSearchResponse(
            MailboxItem item,
            MailMessage mail,
            MailAccount account,
            double score,
            String customSnippet,
            List<String> matchedTerms
    ) {
        String text = mail.getContentText() == null ? "" : mail.getContentText().replaceAll("\\s+", " ").trim();
        String preview = customSnippet != null && !customSnippet.isBlank()
                ? customSnippet
                : (text.length() > 160 ? text.substring(0, 160) : text);
        String excerpt = text.length() > 600 ? text.substring(0, 600) : text;
        String accountEmail = account != null ? account.getEmailAddress() : null;
        String providerType = account != null ? account.getProviderType() : mail.getProviderType();
        return new InternalMailSearchResponse(
                item.getId(),
                item.getId(),
                mail.getId(),
                item.getFolder(),
                mail.getSenderEmail(),
                mail.getSubject(),
                preview,
                preview,
                score,
                "BACKEND",
                item.getPriority(),
                item.getReadFlag(),
                item.getStarFlag(),
                item.getReceivedAt(),
                item.getAccountId(),
                accountEmail,
                providerType,
                excerpt,
                matchedTerms != null ? matchedTerms : List.of()
        );
    }

    private record RankedPair(MailboxItem item, MailSearchRanker.RankedScore ranked) {
    }
}
