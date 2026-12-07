package com.smartmail.workspace.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.attachment.dto.AttachmentResponse;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.entity.MailCategoryAssignment;
import com.smartmail.category.mapper.MailCategoryAssignmentMapper;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.common.util.JsonUtil;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.service.UserSettingService;
import com.smartmail.workspace.dto.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class WorkspaceService {

    private final MailboxItemMapper mailboxItemMapper;
    private final MailMessageMapper mailMessageMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailAiResultMapper aiResultMapper;
    private final MailCategoryMapper categoryMapper;
    private final MailCategoryAssignmentMapper assignmentMapper;
    private final MailAttachmentMapper mailAttachmentMapper;
    private final AiAnalysisTaskMapper analysisTaskMapper;
    private final UserSettingService userSettingService;
    private final MailAccountMapper mailAccountMapper;

    public WorkspaceService(
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailRecipientMapper recipientMapper,
            MailAiResultMapper aiResultMapper,
            MailCategoryMapper categoryMapper,
            MailCategoryAssignmentMapper assignmentMapper,
            MailAttachmentMapper mailAttachmentMapper
    ) {
        this(mailboxItemMapper, mailMessageMapper, recipientMapper, aiResultMapper,
                categoryMapper, assignmentMapper, mailAttachmentMapper, null, null, null);
    }

    public WorkspaceService(
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailRecipientMapper recipientMapper,
            MailAiResultMapper aiResultMapper,
            MailCategoryMapper categoryMapper,
            MailCategoryAssignmentMapper assignmentMapper,
            MailAttachmentMapper mailAttachmentMapper,
            AiAnalysisTaskMapper analysisTaskMapper,
            UserSettingService userSettingService
    ) {
        this(mailboxItemMapper, mailMessageMapper, recipientMapper, aiResultMapper,
                categoryMapper, assignmentMapper, mailAttachmentMapper, analysisTaskMapper, userSettingService, null);
    }

    @Autowired
    public WorkspaceService(
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailRecipientMapper recipientMapper,
            MailAiResultMapper aiResultMapper,
            MailCategoryMapper categoryMapper,
            MailCategoryAssignmentMapper assignmentMapper,
            MailAttachmentMapper mailAttachmentMapper,
            AiAnalysisTaskMapper analysisTaskMapper,
            UserSettingService userSettingService,
            MailAccountMapper mailAccountMapper
    ) {
        this.mailboxItemMapper = mailboxItemMapper;
        this.mailMessageMapper = mailMessageMapper;
        this.recipientMapper = recipientMapper;
        this.aiResultMapper = aiResultMapper;
        this.categoryMapper = categoryMapper;
        this.assignmentMapper = assignmentMapper;
        this.mailAttachmentMapper = mailAttachmentMapper;
        this.analysisTaskMapper = analysisTaskMapper;
        this.userSettingService = userSettingService;
        this.mailAccountMapper = mailAccountMapper;
    }

    public WorkspaceViewsResponse getViews() {
        return getViews(null);
    }

    public WorkspaceViewsResponse getViews(Long accountId) {
        Long userId = UserContext.requireUserId();
        requireOwnedAccountIfPresent(userId, accountId);
        LocalDateTime startOfDay = LocalDate.now().atStartOfDay();

        List<ViewItem> views = accountId == null
                ? List.of(
                        new ViewItem("today", "Today", mailboxItemMapper.countToday(userId, startOfDay)),
                        new ViewItem("important", "Important", mailboxItemMapper.countImportant(userId)),
                        new ViewItem("unread", "Unread", mailboxItemMapper.countUnreadByFolder(userId, "INBOX")),
                        new ViewItem("junk", "Junk", mailboxItemMapper.countByFolder(userId, "JUNK"))
                )
                : List.of(
                        new ViewItem("today", "Today", mailboxItemMapper.countTodayByAccount(userId, accountId, startOfDay)),
                        new ViewItem("important", "Important", mailboxItemMapper.countImportantByAccount(userId, accountId)),
                        new ViewItem("unread", "Unread", mailboxItemMapper.countUnreadByAccountAndFolder(userId, accountId, "INBOX")),
                        new ViewItem("junk", "Junk", mailboxItemMapper.countByAccountAndFolder(userId, accountId, "JUNK"))
                );

        List<FolderItem> folders = accountId == null
                ? List.of(
                        new FolderItem("inbox", "Inbox", mailboxItemMapper.countByFolder(userId, "INBOX")),
                        new FolderItem("sent", "Sent", mailboxItemMapper.countByFolder(userId, "SENT")),
                        new FolderItem("drafts", "Drafts", mailboxItemMapper.countByFolder(userId, "DRAFTS")),
                        new FolderItem("archive", "Archive", mailboxItemMapper.countByFolder(userId, "ARCHIVE")),
                        new FolderItem("trash", "Trash", mailboxItemMapper.countByFolder(userId, "TRASH"))
                )
                : List.of(
                        new FolderItem("inbox", "Inbox", mailboxItemMapper.countByAccountAndFolder(userId, accountId, "INBOX")),
                        new FolderItem("sent", "Sent", mailboxItemMapper.countByAccountAndFolder(userId, accountId, "SENT")),
                        new FolderItem("drafts", "Drafts", mailboxItemMapper.countByAccountAndFolder(userId, accountId, "DRAFTS")),
                        new FolderItem("archive", "Archive", mailboxItemMapper.countByAccountAndFolder(userId, accountId, "ARCHIVE")),
                        new FolderItem("trash", "Trash", mailboxItemMapper.countByAccountAndFolder(userId, accountId, "TRASH"))
                );

        List<MailCategory> categories = categoryMapper.listByUser(userId);
        List<CategoryItem> categoryItems = new ArrayList<>();
        for (MailCategory c : categories) {
            long count = assignmentMapper.countByCategory(c.getId(), userId);
            categoryItems.add(new CategoryItem(c.getId(), c.getName(), c.getColor(), count));
        }

        return new WorkspaceViewsResponse(views, folders, categoryItems);
    }

    public PageResponse<MailItemBriefResponse> listMailItems(
            String view, Long categoryId, String keyword, long page, long pageSize) {
        return listMailItems(view, categoryId, keyword, null, page, pageSize);
    }

    public PageResponse<MailItemBriefResponse> listMailItems(
            String view, Long categoryId, String keyword, Long accountId, long page, long pageSize) {
        Long userId = UserContext.requireUserId();
        requireOwnedAccountIfPresent(userId, accountId);
        long safePage = Math.max(page, 1);
        long safeSize = Math.min(Math.max(pageSize, 1), 50);

        String normalizedView = view == null ? "inbox" : view.trim().toLowerCase(Locale.ROOT);
        boolean hasFilter = categoryId != null || (keyword != null && !keyword.isBlank());
        boolean useAllView = "all".equals(normalizedView);

        List<MailboxItem> items;
        long total;
        boolean mapperPaged = false;
        if ("today".equals(normalizedView)) {
            items = accountId == null
                    ? mailboxItemMapper.listToday(userId, LocalDate.now().atStartOfDay())
                    : mailboxItemMapper.listTodayByAccount(userId, accountId, LocalDate.now().atStartOfDay());
            total = items.size();
        } else if ("important".equals(normalizedView)) {
            items = accountId == null
                    ? mailboxItemMapper.listImportant(userId)
                    : mailboxItemMapper.listImportantByAccount(userId, accountId);
            total = items.size();
        } else if ("unread".equals(normalizedView)) {
            items = accountId == null
                    ? mailboxItemMapper.listUnread(userId)
                    : mailboxItemMapper.listUnreadByAccount(userId, accountId);
            total = items.size();
        } else if ("starred".equals(normalizedView)) {
            List<MailboxItem> visible = accountId == null
                    ? mailboxItemMapper.listVisibleByUser(userId)
                    : mailboxItemMapper.listVisibleByUserAndAccount(userId, accountId);
            items = visible.stream()
                    .filter(it -> Boolean.TRUE.equals(it.getStarFlag()))
                    .collect(Collectors.toList());
            total = items.size();
        } else if (useAllView) {
            items = accountId == null
                    ? mailboxItemMapper.listVisibleByUser(userId)
                    : mailboxItemMapper.listVisibleByUserAndAccount(userId, accountId);
            total = items.size();
        } else {
            String folder = mapViewToFolder(normalizedView);
            if (hasFilter) {
                items = accountId == null
                        ? mailboxItemMapper.listAllByFolder(userId, folder)
                        : mailboxItemMapper.listAllByAccountAndFolder(userId, accountId, folder);
                total = items.size();
            } else {
                long offset = (safePage - 1) * safeSize;
                items = accountId == null
                        ? mailboxItemMapper.listByFolder(userId, folder, safeSize, offset)
                        : mailboxItemMapper.listByAccountAndFolder(userId, accountId, folder, safeSize, offset);
                total = accountId == null
                        ? mailboxItemMapper.countByFolder(userId, folder)
                        : mailboxItemMapper.countByAccountAndFolder(userId, accountId, folder);
                mapperPaged = true;
            }
        }

        if (categoryId != null) {
            List<Long> mailIdsInCategory = assignmentMapper.listMailIdsByCategory(categoryId, userId);
            Set<Long> mailIdsSet = new HashSet<>(mailIdsInCategory);
            items = items.stream()
                    .filter(it -> mailIdsSet.contains(it.getMailId()))
                    .collect(Collectors.toList());
            total = items.size();
        }

        if (keyword != null && !keyword.isBlank()) {
            String lowerKw = keyword.trim().toLowerCase(Locale.ROOT);
            Set<Long> matchingMailIds = new HashSet<>();
            for (MailboxItem it : items) {
                MailMessage msg = mailMessageMapper.selectById(it.getMailId());
                if (msg != null && (
                        (msg.getSubject() != null && msg.getSubject().toLowerCase(Locale.ROOT).contains(lowerKw)) ||
                                (msg.getSenderEmail() != null && msg.getSenderEmail().toLowerCase(Locale.ROOT).contains(lowerKw)) ||
                                (msg.getContentText() != null && msg.getContentText().toLowerCase(Locale.ROOT).contains(lowerKw))
                )) {
                    matchingMailIds.add(it.getMailId());
                }
            }
            items = items.stream()
                    .filter(it -> matchingMailIds.contains(it.getMailId()))
                    .collect(Collectors.toList());
            total = items.size();
        }

        if (!mapperPaged) {
            long offset = (safePage - 1) * safeSize;
            int from = (int) Math.min(offset, Integer.MAX_VALUE);
            int to = (int) Math.min(offset + safeSize, items.size());
            if (from >= items.size()) {
                items = List.of();
            } else {
                items = items.subList(from, to);
            }
        }

        List<MailItemBriefResponse> records = new ArrayList<>();
        Set<Long> mailIds = items.stream().map(MailboxItem::getMailId).collect(Collectors.toSet());
        Map<Long, MailMessage> messageMap = loadMessages(mailIds);
        Map<Long, List<MailAiResult>> aiResultsMap = loadAiResultsMap(mailIds, userId);
        Map<Long, List<MailItemBriefResponse.CategoryBrief>> categoriesMap = loadCategoriesMap(mailIds, userId);
        Map<Long, MailAccount> accountMap = loadAccountMap(userId);
        boolean aiEnabled = isUserAiEnabled(userId);

        for (MailboxItem item : items) {
            MailMessage msg = messageMap.get(item.getMailId());
            if (msg == null) continue;

            List<MailAiResult> aiResults = aiResultsMap.getOrDefault(item.getMailId(), List.of());
            ParsedAnalysis parsed = parseAiResults(aiResults, resolveTaskStatus(item.getId(), userId, aiEnabled));
            String summaryPreview = !parsed.summary().isEmpty()
                    ? shorten(parsed.summary().get(0), 80)
                    : shorten(msg.getContentText(), 80);

            List<MailItemBriefResponse.CategoryBrief> cats = categoriesMap.getOrDefault(item.getMailId(), List.of());
            MailItemBriefResponse.CategoryBrief primaryCat = !cats.isEmpty()
                    ? cats.get(0)
                    : new MailItemBriefResponse.CategoryBrief(null, "Other", "#64748b");

            MailAccount acc = item.getAccountId() != null ? accountMap.get(item.getAccountId()) : null;
            String accountEmail = acc != null ? acc.getEmailAddress() : null;
            String providerType = acc != null ? acc.getProviderType() : msg.getProviderType();

            records.add(new MailItemBriefResponse(
                    item.getId(),
                    item.getMailId(),
                    item.getFolder(),
                    msg.getSenderEmail(),
                    msg.getSubject(),
                    summaryPreview,
                    primaryCat,
                    parsed.status(),
                    item.getReadFlag(),
                    item.getStarFlag(),
                    item.getPriority(),
                    msg.getHasAttachment(),
                    item.getReceivedAt(),
                    parsed.riskLevel(),
                    cats,
                    item.getAccountId(),
                    accountEmail,
                    providerType,
                    item.getSyncStatus() != null ? item.getSyncStatus() : "SYNCED"
            ));
        }

        return new PageResponse<>(records, total, safePage, safeSize);
    }

    public MailItemDetailResponse getMailItemDetail(Long itemId) {
        Long userId = UserContext.requireUserId();
        MailboxItem item = mailboxItemMapper.selectById(itemId);
        if (item == null || !item.getUserId().equals(userId) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮件不存在或无权访问");
        }

        MailMessage msg = mailMessageMapper.selectById(item.getMailId());
        if (msg == null) {
            throw new BusinessException(404, "邮件原文不存在");
        }

        boolean senderView = msg.getSenderId() != null && msg.getSenderId().equals(userId);
        List<MailRecipient> recipients = recipientMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MailRecipient>()
                        .eq("mail_id", item.getMailId())
        );
        List<String> recipientEmails = recipients.stream()
                .filter(r -> senderView || !"BCC".equals(r.getRecipientType()))
                .map(MailRecipient::getRecipientEmail)
                .collect(Collectors.toList());

        boolean aiEnabled = isUserAiEnabled(userId);
        List<MailAiResult> aiResults = aiResultMapper.listByMailAndUser(item.getMailId(), userId);
        ParsedAnalysis parsed = parseAiResults(aiResults, resolveTaskStatus(item.getId(), userId, aiEnabled));

        List<MailItemBriefResponse.CategoryBrief> categories = loadCategoriesForMail(item.getMailId(), userId);
        MailItemBriefResponse.CategoryBrief catBrief = !categories.isEmpty()
                ? categories.get(0)
                : new MailItemBriefResponse.CategoryBrief(null, "Other", "#64748b");
        boolean junk = parsed.junk() || "JUNK".equals(item.getFolder())
                || categories.stream().anyMatch(c -> "Junk Mail".equalsIgnoreCase(c.name()));

        List<MailAttachment> attachments = mailAttachmentMapper.listByMailId(item.getMailId());
        List<AttachmentResponse> attachmentResponses = attachments.stream()
                .map(a -> new AttachmentResponse(
                        a.getId(), a.getOriginalName(), a.getMimeType(), a.getFileSize(),
                        "/api/v1/attachments/" + a.getId() + "/download"))
                .collect(Collectors.toList());

        MailAccount detailAccount = (item.getAccountId() != null && mailAccountMapper != null)
                ? mailAccountMapper.findByIdAndUser(item.getAccountId(), userId)
                : null;
        String detailAccountEmail = detailAccount != null ? detailAccount.getEmailAddress() : null;
        String detailProviderType = detailAccount != null ? detailAccount.getProviderType() : msg.getProviderType();

        return new MailItemDetailResponse(
                item.getId(),
                item.getMailId(),
                item.getFolder(),
                msg.getSenderEmail(),
                recipientEmails,
                msg.getSubject(),
                msg.getContentText(),
                msg.getContentHtml(),
                item.getReadFlag(),
                item.getStarFlag(),
                item.getPriority(),
                new MailItemDetailResponse.AnalysisSummary(
                        parsed.status(),
                        parsed.summary(),
                        catBrief,
                        categories,
                        junk,
                        parsed.riskLevel(),
                        parsed.riskHints(),
                        parsed.priorityScore(),
                        parsed.mode(),
                        parsed.provider(),
                        parsed.model(),
                        parsed.fallbackReason()
                ),
                attachmentResponses,
                new MailItemDetailResponse.AgentAvailability(aiEnabled),
                msg.getSentAt(),
                item.getAccountId(),
                detailAccountEmail,
                detailProviderType,
                item.getSyncStatus() != null ? item.getSyncStatus() : "SYNCED"
        );
    }

    private void requireOwnedAccountIfPresent(Long userId, Long accountId) {
        if (accountId != null && mailAccountMapper != null
                && mailAccountMapper.findByIdAndUser(accountId, userId) == null) {
            throw new BusinessException(404, "邮箱账户不存在或无权访问");
        }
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
        for (MailAccount account : accounts) {
            map.put(account.getId(), account);
        }
        return map;
    }

    private boolean isUserAiEnabled(Long userId) {
        if (userSettingService == null) {
            return true;
        }
        return Boolean.TRUE.equals(userSettingService.ensure(userId).getAiEnabled());
    }

    private String resolveTaskStatus(Long itemId, Long userId, boolean aiEnabled) {
        if (!aiEnabled) {
            return "DISABLED";
        }
        if (analysisTaskMapper == null) {
            return "PENDING";
        }
        AiAnalysisTask task = analysisTaskMapper.findLatestByItemAndUser(itemId, userId);
        return task != null && task.getStatus() != null ? task.getStatus() : "PENDING";
    }

    private ParsedAnalysis parseAiResults(List<MailAiResult> aiResults, String fallbackStatus) {
        if (aiResults == null || aiResults.isEmpty()) {
            return new ParsedAnalysis(fallbackStatus, List.of(), false, "LOW", List.of(), null, null, null, null, null);
        }
        String status = fallbackStatus;
        List<String> summaryPoints = List.of();
        boolean junk = false;
        String riskLevel = "LOW";
        List<String> riskHints = List.of();
        Integer priorityScore = null;
        String mode = null;
        String provider = null;
        String model = null;
        String fallbackReason = null;

        for (MailAiResult r : aiResults) {
            String type = r.getResultType() == null ? "" : r.getResultType().toUpperCase(Locale.ROOT);
            if (!Set.of("ANALYSIS", "ANALYZE", "SUMMARY").contains(type)) {
                continue;
            }
            if (r.getStatus() != null) {
                status = "SUCCESS".equalsIgnoreCase(r.getStatus()) ? "SUCCEEDED" : r.getStatus();
            }
            JsonNode root = JsonUtil.parseTree(r.getResultJson());
            if (summaryPoints.isEmpty() && root.has("summary") && root.get("summary").isArray()) {
                List<String> extracted = new ArrayList<>();
                for (JsonNode n : root.get("summary")) {
                    String text = n.asText("").trim();
                    if (!text.isEmpty()) {
                        extracted.add(text);
                    }
                    if (extracted.size() >= 3) break;
                }
                if (!extracted.isEmpty()) {
                    summaryPoints = extracted;
                }
            }
            if (riskHints.isEmpty() && root.has("riskHints") && root.get("riskHints").isArray()) {
                List<String> hints = new ArrayList<>();
                for (JsonNode n : root.get("riskHints")) {
                    String text = n.asText("").trim();
                    if (!text.isEmpty()) {
                        hints.add(text);
                    }
                }
                if (!hints.isEmpty()) {
                    riskHints = hints;
                }
            }
            if (root.hasNonNull("riskLevel")) {
                riskLevel = root.get("riskLevel").asText("LOW");
            }
            if (root.has("junk")) {
                junk = junk || root.get("junk").asBoolean(false);
            } else if (root.has("spam")) {
                junk = junk || root.get("spam").asBoolean(false);
            }
            if (priorityScore == null && root.has("priorityScore") && root.get("priorityScore").isNumber()) {
                priorityScore = root.get("priorityScore").asInt();
            }
            if (mode == null) {
                JsonNode info = root.get("modelInfo");
                if (info != null && info.isObject()) {
                    if (info.hasNonNull("mode")) mode = info.get("mode").asText();
                    if (info.hasNonNull("provider")) provider = info.get("provider").asText();
                    if (info.hasNonNull("model")) model = info.get("model").asText();
                    if (info.hasNonNull("fallbackReason")) fallbackReason = info.get("fallbackReason").asText();
                } else {
                    if (root.hasNonNull("mode")) mode = root.get("mode").asText();
                    if (root.hasNonNull("provider")) provider = root.get("provider").asText();
                    if (root.hasNonNull("model")) model = root.get("model").asText();
                    if (root.hasNonNull("fallbackReason")) fallbackReason = root.get("fallbackReason").asText();
                }
            }
            if (!summaryPoints.isEmpty() && !"SUMMARY".equals(type)) {
                break;
            }
        }
        return new ParsedAnalysis(status, summaryPoints, junk, riskLevel, riskHints, priorityScore, mode, provider, model, fallbackReason);
    }

    private String mapViewToFolder(String view) {
        return switch (view) {
            case "sent" -> "SENT";
            case "drafts" -> "DRAFTS";
            case "archive" -> "ARCHIVE";
            case "trash" -> "TRASH";
            case "junk" -> "JUNK";
            default -> "INBOX";
        };
    }

    private Map<Long, MailMessage> loadMessages(Set<Long> mailIds) {
        if (mailIds.isEmpty()) return Map.of();
        List<MailMessage> msgs = mailMessageMapper.selectBatchIds(mailIds);
        Map<Long, MailMessage> map = new HashMap<>();
        for (MailMessage m : msgs) {
            map.put(m.getId(), m);
        }
        return map;
    }

    private Map<Long, List<MailAiResult>> loadAiResultsMap(Set<Long> mailIds, Long userId) {
        Map<Long, List<MailAiResult>> map = new HashMap<>();
        for (Long mailId : mailIds) {
            List<MailAiResult> results = aiResultMapper.listByMailAndUser(mailId, userId);
            if (results != null && !results.isEmpty()) {
                map.put(mailId, results);
            }
        }
        return map;
    }

    private Map<Long, List<MailItemBriefResponse.CategoryBrief>> loadCategoriesMap(Set<Long> mailIds, Long userId) {
        Map<Long, List<MailItemBriefResponse.CategoryBrief>> map = new HashMap<>();
        for (Long mailId : mailIds) {
            map.put(mailId, loadCategoriesForMail(mailId, userId));
        }
        return map;
    }

    private List<MailItemBriefResponse.CategoryBrief> loadCategoriesForMail(Long mailId, Long userId) {
        List<MailCategory> cats = assignmentMapper.listCategoriesByMailAndUser(mailId, userId);
        if (cats != null && !cats.isEmpty()) {
            return cats.stream()
                    .map(c -> new MailItemBriefResponse.CategoryBrief(c.getId(), c.getName(), c.getColor()))
                    .toList();
        }
        MailCategoryAssignment assignment = assignmentMapper.findByMailAndUser(mailId, userId);
        if (assignment != null) {
            MailCategory cat = categoryMapper.selectById(assignment.getCategoryId());
            if (cat != null) {
                return List.of(new MailItemBriefResponse.CategoryBrief(cat.getId(), cat.getName(), cat.getColor()));
            }
        }
        return List.of();
    }

    private String shorten(String text, int maxLen) {
        if (text == null) return "";
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() > maxLen ? normalized.substring(0, maxLen) + "..." : normalized;
    }

    private record ParsedAnalysis(
            String status,
            List<String> summary,
            boolean junk,
            String riskLevel,
            List<String> riskHints,
            Integer priorityScore,
            String mode,
            String provider,
            String model,
            String fallbackReason
    ) {}
}
