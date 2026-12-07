package com.smartmail.analysis.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.analysis.dto.AnalysisRetryResponse;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.common.util.JsonUtil;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private static final int MAX_BATCH_SIZE = 5;
    private static final int MAX_RETRY = 3;

    private final AiAnalysisTaskMapper taskMapper;
    private final AiService aiService;
    private final MailboxItemMapper mailboxItemMapper;
    private final MailMessageMapper mailMessageMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailAttachmentMapper attachmentMapper;
    private final MailCategoryMapper categoryMapper;
    private final CategoryService categoryService;
    private final MailAiResultMapper aiResultMapper;
    private final UserSettingService userSettingService;
    private final TransactionTemplate transactionTemplate;
    private final boolean llmEnabled;

    public AnalysisService(
            AiAnalysisTaskMapper taskMapper,
            AiService aiService,
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailRecipientMapper recipientMapper,
            MailAttachmentMapper attachmentMapper,
            MailCategoryMapper categoryMapper,
            CategoryService categoryService,
            MailAiResultMapper aiResultMapper
    ) {
        this(taskMapper, aiService, mailboxItemMapper, mailMessageMapper, recipientMapper,
                attachmentMapper, categoryMapper, categoryService, aiResultMapper, null, null, true);
    }

    @Autowired
    public AnalysisService(
            AiAnalysisTaskMapper taskMapper,
            AiService aiService,
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailRecipientMapper recipientMapper,
            MailAttachmentMapper attachmentMapper,
            MailCategoryMapper categoryMapper,
            CategoryService categoryService,
            MailAiResultMapper aiResultMapper,
            UserSettingService userSettingService,
            TransactionTemplate transactionTemplate,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this.taskMapper = taskMapper;
        this.aiService = aiService;
        this.mailboxItemMapper = mailboxItemMapper;
        this.mailMessageMapper = mailMessageMapper;
        this.recipientMapper = recipientMapper;
        this.attachmentMapper = attachmentMapper;
        this.categoryMapper = categoryMapper;
        this.categoryService = categoryService;
        this.aiResultMapper = aiResultMapper;
        this.userSettingService = userSettingService;
        this.transactionTemplate = transactionTemplate;
        this.llmEnabled = llmEnabled;
    }

    public void createTask(Long itemId, Long mailId, Long userId) {
        createTask(itemId, mailId, userId, null);
    }

    public void createTask(Long itemId, Long mailId, Long userId, Long accountId) {
        AiAnalysisTask existing = taskMapper.findLatestByItemAndUser(itemId, userId);
        if (existing != null && "PENDING".equals(existing.getStatus())) {
            return;
        }
        AiAnalysisTask task = new AiAnalysisTask();
        task.setItemId(itemId);
        task.setMailId(mailId);
        task.setUserId(userId);
        task.setAccountId(accountId);
        task.setTaskType("FULL_ANALYSIS");
        task.setStatus("PENDING");
        task.setRetryCount(0);
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.insert(task);
    }

    public void processNextBatch() {
        try {
            var tasks = taskMapper.listPending(MAX_BATCH_SIZE);
            for (AiAnalysisTask task : tasks) {
                processOne(task);
            }
        } catch (Exception e) {
            log.error("Analysis batch processing error", e);
        }
    }

    public void processOne(AiAnalysisTask task) {
        if (!isUserAiEnabled(task.getUserId())) {
            task.setStatus("DISABLED");
            task.setErrorMessage("User AI Plugin disabled");
            task.setUpdatedAt(LocalDateTime.now());
            taskMapper.updateById(task);
            return;
        }
        try {
            Map<String, Object> response = aiService.analyzeMail(buildPluginRequest(task));
            String status = stringValue(response.get("status"), "FAILED");
            if ("SUCCEEDED".equals(status) || "PARTIAL".equals(status)) {
                persistOutcomeInTransaction(task, response, status);
                return;
            } else if ("DISABLED".equals(status)) {
                task.setStatus("DISABLED");
            } else {
                throw new BusinessException(502, stringValue(response.get("message"), "Agent Plugin analysis failed"));
            }
        } catch (Exception e) {
            log.warn("AI analysis failed for mailId={} userId={}: {}", task.getMailId(), task.getUserId(), e.getMessage());
            int retries = task.getRetryCount() + 1;
            if (retries >= MAX_RETRY) {
                task.setStatus("FAILED");
                task.setErrorMessage(truncate(e.getMessage(), 480));
            } else {
                task.setStatus("PENDING");
                task.setErrorMessage(truncate(e.getMessage(), 480));
            }
            task.setRetryCount(retries);
        }
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);
    }

    private void persistOutcomeInTransaction(AiAnalysisTask task, Map<String, Object> response, String status) {
        Runnable work = () -> {
            saveAnalysisResult(task, response, status);
            applyAnalysisOutcome(task, response);
            task.setStatus("SUCCEEDED");
            task.setErrorMessage(null);
            task.setUpdatedAt(LocalDateTime.now());
            taskMapper.updateById(task);
        };
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(tx -> work.run());
        } else {
            work.run();
        }
    }

    public AnalysisRetryResponse retryForMailItem(Long itemId) {
        Long userId = UserContext.requireUserId();
        var item = mailboxItemMapper.selectById(itemId);
        if (item == null || !item.getUserId().equals(userId) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮件条目不存在");
        }
        if (!aiService.isGloballyEnabled() || !isUserAiEnabled(userId)) {
            return new AnalysisRetryResponse("DISABLED");
        }
        AiAnalysisTask existing = taskMapper.findLatestByItemAndUser(itemId, userId);
        if (existing != null && "PENDING".equals(existing.getStatus())) {
            processOne(existing);
            AiAnalysisTask updated = taskMapper.selectById(existing.getId());
            return new AnalysisRetryResponse(updated != null ? updated.getStatus() : "PENDING");
        }
        createTask(item.getId(), item.getMailId(), userId);
        AiAnalysisTask created = taskMapper.findLatestByItemAndUser(itemId, userId);
        if (created != null) {
            processOne(created);
            AiAnalysisTask updated = taskMapper.selectById(created.getId());
            return new AnalysisRetryResponse(updated != null ? updated.getStatus() : "PENDING");
        }
        return new AnalysisRetryResponse("PENDING");
    }

    public Map<String, Object> reanalyzeRecent(int limit) {
        return reanalyzeRecent(limit, null);
    }

    public Map<String, Object> reanalyzeRecent(int limit, Long accountId) {
        Long userId = UserContext.requireUserId();
        int safeLimit = Math.max(1, Math.min(limit, 20));
        if (!aiService.isGloballyEnabled() || !isUserAiEnabled(userId)) {
            return Map.of("queuedCount", 0, "checkedCount", 0, "status", "DISABLED");
        }
        List<MailboxItem> visible = mailboxItemMapper.listVisibleByUser(userId);
        if (visible == null || visible.isEmpty()) {
            return Map.of("queuedCount", 0, "checkedCount", 0, "status", "SUCCEEDED");
        }
        List<MailboxItem> candidates = visible.stream()
                .filter(i -> "INBOX".equals(i.getFolder()) || "JUNK".equals(i.getFolder()))
                .filter(i -> accountId == null || accountId.equals(i.getAccountId()))
                .sorted(Comparator.comparing(MailboxItem::getReceivedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(MailboxItem::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(safeLimit)
                .toList();
        int queued = 0;
        for (MailboxItem item : candidates) {
            AiAnalysisTask latest = taskMapper.findLatestByItemAndUser(item.getId(), userId);
            if (latest == null || !"PENDING".equals(latest.getStatus())) {
                createTask(item.getId(), item.getMailId(), userId, item.getAccountId());
                queued++;
            }
        }
        return Map.of("queuedCount", queued, "checkedCount", candidates.size(), "status", "QUEUED");
    }

    private boolean isUserAiEnabled(Long userId) {
        if (userSettingService == null) {
            return true;
        }
        return Boolean.TRUE.equals(userSettingService.ensure(userId).getAiEnabled());
    }

    private Map<String, Object> buildPluginRequest(AiAnalysisTask task) {
        MailboxItem item = mailboxItemMapper.selectById(task.getItemId());
        MailMessage mail = mailMessageMapper.selectById(task.getMailId());
        if (item == null || mail == null) {
            throw new BusinessException(404, "分析任务对应邮件不存在");
        }
        categoryService.ensureDefaultCategories(task.getUserId());
        List<String> recipients = recipientMapper.selectList(
                        new QueryWrapper<MailRecipient>()
                                .eq("mail_id", mail.getId())
                ).stream()
                .map(MailRecipient::getRecipientEmail)
                .toList();
        List<Map<String, Object>> attachments = attachmentMapper.listByMailId(mail.getId()).stream()
                .map(this::attachmentPayload)
                .toList();
        List<Map<String, Object>> categories = categoryMapper.listByUser(task.getUserId()).stream()
                .map(category -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", category.getId());
                    row.put("name", category.getName());
                    return row;
                })
                .toList();

        Map<String, Object> mailPayload = new LinkedHashMap<>();
        mailPayload.put("mailId", mail.getId());
        mailPayload.put("senderEmail", mail.getSenderEmail());
        mailPayload.put("senderDisplayName", mail.getSenderEmail());
        mailPayload.put("recipients", recipients);
        mailPayload.put("subject", mail.getSubject());
        mailPayload.put("contentText", mail.getContentText());
        mailPayload.put("contentHtml", mail.getContentHtml());
        mailPayload.put("attachments", attachments);
        mailPayload.put("sentAt", mail.getSentAt() != null ? mail.getSentAt().toString() : null);

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("taskId", String.valueOf(task.getId()));
        request.put("userId", task.getUserId());
        request.put("mailItemId", task.getItemId());
        request.put("mail", mailPayload);
        request.put("userCategories", categories);
        request.put("behaviorSignals", computeBehaviorSignals(task.getUserId()));
        Map<String, Object> pluginConfig = null;
        if (userSettingService != null) {
            UserSetting setting = userSettingService.ensure(task.getUserId());
            pluginConfig = userSettingService.buildPluginConfig(setting, llmEnabled);
        }
        if (pluginConfig == null || pluginConfig.isEmpty()) {
            pluginConfig = Map.of(
                    "aiPluginEnabled", true,
                    "provider", "RULES",
                    "llmEnabled", llmEnabled,
                    "ragEnabled", true
            );
        }
        request.put("pluginConfig", pluginConfig);
        return request;
    }

    private Map<String, Object> computeBehaviorSignals(Long userId) {
        List<MailboxItem> visible = mailboxItemMapper.listVisibleByUser(userId);
        if (visible == null || visible.isEmpty()) {
            return Map.of(
                    "frequentSenders", List.of(),
                    "recentRepliedSenders", List.of(),
                    "recentMarkedJunkSenders", List.of()
            );
        }
        Set<Long> mailIds = visible.stream().map(MailboxItem::getMailId).collect(Collectors.toSet());
        if (mailIds.isEmpty()) {
            return Map.of(
                    "frequentSenders", List.of(),
                    "recentRepliedSenders", List.of(),
                    "recentMarkedJunkSenders", List.of()
            );
        }
        Map<Long, MailMessage> msgMap = new HashMap<>();
        List<MailMessage> msgs = mailMessageMapper.selectBatchIds(mailIds);
        if (msgs != null) {
            for (MailMessage msg : msgs) {
                msgMap.put(msg.getId(), msg);
            }
        }
        Map<String, Integer> senderCounts = new HashMap<>();
        Set<String> junkSenders = new LinkedHashSet<>();
        Set<Long> repliedParentIds = new LinkedHashSet<>();
        for (MailboxItem mi : visible) {
            MailMessage msg = msgMap.get(mi.getMailId());
            if (msg == null) continue;
            if (!"SENT".equals(mi.getFolder()) && msg.getSenderEmail() != null) {
                String sender = msg.getSenderEmail().trim().toLowerCase();
                senderCounts.merge(sender, 1, Integer::sum);
                if ("JUNK".equals(mi.getFolder())) {
                    junkSenders.add(sender);
                }
            }
            if ("SENT".equals(mi.getFolder()) && msg.getParentMailId() != null) {
                repliedParentIds.add(msg.getParentMailId());
            }
        }
        List<String> frequentSenders = senderCounts.entrySet().stream()
                .filter(e -> e.getValue() >= 2)
                .map(Map.Entry::getKey)
                .toList();
        Set<String> repliedSenders = new LinkedHashSet<>();
        for (Long parentId : repliedParentIds) {
            MailMessage parent = msgMap.get(parentId);
            if (parent != null && parent.getSenderEmail() != null) {
                repliedSenders.add(parent.getSenderEmail().trim().toLowerCase());
            }
        }
        return Map.of(
                "frequentSenders", frequentSenders,
                "recentRepliedSenders", List.copyOf(repliedSenders),
                "recentMarkedJunkSenders", List.copyOf(junkSenders)
        );
    }

    private Map<String, Object> attachmentPayload(MailAttachment attachment) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("fileName", attachment.getOriginalName());
        row.put("mimeType", attachment.getMimeType());
        row.put("fileSize", attachment.getFileSize());
        return row;
    }

    private void saveAnalysisResult(AiAnalysisTask task, Map<String, Object> response, String status) {
        MailAiResult result = new MailAiResult();
        result.setMailId(task.getMailId());
        result.setUserId(task.getUserId());
        result.setResultType("ANALYSIS");
        result.setResultJson(JsonUtil.toJson(response));
        result.setStatus(status);
        result.setCreatedAt(LocalDateTime.now());
        result.setUpdatedAt(LocalDateTime.now());
        aiResultMapper.insert(result);
    }

    @SuppressWarnings("unchecked")
    private void applyAnalysisOutcome(AiAnalysisTask task, Map<String, Object> response) {
        MailboxItem item = mailboxItemMapper.selectById(task.getItemId());
        if (item == null) {
            return;
        }
        String priority = stringValue(response.get("priority"), null);
        if (priority != null && Set.of("LOW", "NORMAL", "HIGH", "URGENT").contains(priority)) {
            item.setPriority(priority);
        }
        if (Boolean.TRUE.equals(response.get("junk"))) {
            item.setFolder("JUNK");
        }
        item.setUpdatedAt(LocalDateTime.now());
        mailboxItemMapper.updateById(item);

        Object categoryObj = response.get("category");
        if (categoryObj instanceof Map<?, ?> category) {
            Long categoryId = longValue(category.get("id"));
            if (categoryId != null) {
                categoryService.assignCategoryForUser(task.getMailId(), task.getUserId(), categoryId, "AI");
            } else {
                String name = stringValue(category.get("name"), null);
                MailCategory fallback = name == null ? null : categoryService.findDefaultCategory(task.getUserId(), name);
                if (fallback != null) {
                    categoryService.assignCategoryForUser(task.getMailId(), task.getUserId(), fallback.getId(), "AI");
                }
            }
        }
    }

    private String stringValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private String truncate(String value, int maxLen) {
        if (value == null) return null;
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private Long longValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
