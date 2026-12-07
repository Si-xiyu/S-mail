package com.smartmail.ai.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.common.util.JsonUtil;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/ai")
public class AiWritingController {

    private final AiService aiService;
    private final UserSettingService userSettingService;
    private final MailboxItemMapper mailboxItemMapper;
    private final MailMessageMapper mailMessageMapper;
    private final MailAiResultMapper aiResultMapper;
    private final MailAccountMapper mailAccountMapper;
    private final boolean llmEnabled;

    public AiWritingController(
            AiService aiService,
            UserSettingService userSettingService,
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailAiResultMapper aiResultMapper,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this(aiService, userSettingService, mailboxItemMapper, mailMessageMapper, aiResultMapper, null, llmEnabled);
    }

    @Autowired
    public AiWritingController(
            AiService aiService,
            UserSettingService userSettingService,
            MailboxItemMapper mailboxItemMapper,
            MailMessageMapper mailMessageMapper,
            MailAiResultMapper aiResultMapper,
            MailAccountMapper mailAccountMapper,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this.aiService = aiService;
        this.userSettingService = userSettingService;
        this.mailboxItemMapper = mailboxItemMapper;
        this.mailMessageMapper = mailMessageMapper;
        this.aiResultMapper = aiResultMapper;
        this.mailAccountMapper = mailAccountMapper;
        this.llmEnabled = llmEnabled;
    }

    @PostMapping("/compose")
    public ApiResponse<Map<String, Object>> compose(@RequestBody Map<String, Object> request) {
        UserSetting setting = requireAiEnabled();
        Map<String, Object> payload = new LinkedHashMap<>(request != null ? request : Map.of());
        payload.put("pluginConfig", pluginConfigFor(setting));
        return ApiResponse.ok(aiService.composeMail(payload));
    }

    @PostMapping("/rewrite")
    public ApiResponse<Map<String, Object>> rewrite(@RequestBody Map<String, Object> request) {
        UserSetting setting = requireAiEnabled();
        Map<String, Object> payload = new LinkedHashMap<>(request != null ? request : Map.of());
        payload.put("pluginConfig", pluginConfigFor(setting));
        return ApiResponse.ok(aiService.rewriteMail(payload));
    }

    @PostMapping("/pre-send-check")
    public ApiResponse<Map<String, Object>> preSendCheck(@RequestBody Map<String, Object> request) {
        Long userId = UserContext.requireUserId();
        UserSetting setting = userSettingService.ensure(userId);
        if (!aiService.isGloballyEnabled()
                || (setting != null && !Boolean.TRUE.equals(setting.getAiEnabled()))
                || (setting != null && Boolean.FALSE.equals(setting.getPreSendCheckEnabled()))) {
            return ApiResponse.ok(Map.of(
                    "needsAttention", false,
                    "issues", List.of(),
                    "mode", "disabled"
            ));
        }
        Map<String, Object> payload = new LinkedHashMap<>(request != null ? request : Map.of());
        payload.put("pluginConfig", pluginConfigFor(setting));
        return ApiResponse.ok(aiService.preSendCheck(payload));
    }

    public ApiResponse<Map<String, Object>> dailyBriefing() {
        return dailyBriefing(null);
    }

    @PostMapping("/briefing")
    public ApiResponse<Map<String, Object>> dailyBriefing(@RequestParam(required = false) Long accountId) {
        Long userId = UserContext.requireUserId();
        UserSetting setting = requireAiEnabled();
        if (accountId != null && mailAccountMapper != null
                && mailAccountMapper.findByIdAndUser(accountId, userId) == null) {
            throw new BusinessException(404, "邮箱账户不存在或无权访问");
        }

        List<MailboxItem> visible = mailboxItemMapper.listVisibleByUser(userId);
        List<MailboxItem> inboxItems = (visible == null ? List.<MailboxItem>of() : visible).stream()
                .filter(i -> "INBOX".equals(i.getFolder()))
                .filter(i -> accountId == null || accountId.equals(i.getAccountId()))
                .sorted(Comparator.comparing(MailboxItem::getReadFlag, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(MailboxItem::getReceivedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(15)
                .toList();

        Map<Long, MailAccount> accountMap = new HashMap<>();
        if (mailAccountMapper != null) {
            List<MailAccount> accounts = mailAccountMapper.listByUser(userId);
            if (accounts != null) {
                for (MailAccount account : accounts) {
                    accountMap.put(account.getId(), account);
                }
            }
        }

        Set<Long> mailIds = inboxItems.stream().map(MailboxItem::getMailId).collect(Collectors.toSet());
        Map<Long, MailMessage> msgMap = new HashMap<>();
        if (!mailIds.isEmpty()) {
            List<MailMessage> msgs = mailMessageMapper.selectBatchIds(mailIds);
            if (msgs != null) {
                for (MailMessage msg : msgs) {
                    msgMap.put(msg.getId(), msg);
                }
            }
        }

        List<Map<String, Object>> mailInputs = new ArrayList<>();
        for (MailboxItem item : inboxItems) {
            MailMessage msg = msgMap.get(item.getMailId());
            if (msg == null) continue;
            MailAccount acc = item.getAccountId() != null ? accountMap.get(item.getAccountId()) : null;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("mailItemId", item.getId());
            row.put("accountId", item.getAccountId());
            row.put("accountEmail", acc != null ? acc.getEmailAddress() : null);
            row.put("providerType", acc != null ? acc.getProviderType() : msg.getProviderType());
            row.put("subject", msg.getSubject());
            row.put("senderEmail", msg.getSenderEmail());
            row.put("receivedAt", item.getReceivedAt() != null ? item.getReceivedAt().toString() : null);
            row.put("read", Boolean.TRUE.equals(item.getReadFlag()));
            row.put("priority", item.getPriority() != null ? item.getPriority() : "NORMAL");
            row.put("snippet", shorten(msg.getContentText(), 160));
            row.put("summary", extractSummaryPoints(item.getMailId(), userId));
            mailInputs.add(row);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mails", mailInputs);
        payload.put("pluginConfig", pluginConfigFor(setting));
        return ApiResponse.ok(aiService.dailyBriefing(payload));
    }

    private UserSetting requireAiEnabled() {
        Long userId = UserContext.requireUserId();
        UserSetting setting = userSettingService.ensure(userId);
        if (!aiService.isGloballyEnabled() || (setting != null && !Boolean.TRUE.equals(setting.getAiEnabled()))) {
            throw new BusinessException(400, "AI 插件当前已关闭，请在设置中开启后再使用");
        }
        return setting;
    }

    private Map<String, Object> pluginConfigFor(UserSetting setting) {
        Map<String, Object> config = userSettingService.buildPluginConfig(setting, llmEnabled);
        if (config != null && !config.isEmpty()) {
            return config;
        }
        return Map.of("aiPluginEnabled", true, "llmEnabled", llmEnabled, "ragEnabled", true);
    }

    private List<String> extractSummaryPoints(Long mailId, Long userId) {
        List<MailAiResult> results = aiResultMapper.listByMailAndUser(mailId, userId);
        if (results == null) return List.of();
        for (MailAiResult r : results) {
            if ("ANALYSIS".equalsIgnoreCase(r.getResultType()) || "SUMMARY".equalsIgnoreCase(r.getResultType())) {
                JsonNode root = JsonUtil.parseTree(r.getResultJson());
                if (root.has("summary") && root.get("summary").isArray()) {
                    List<String> points = new ArrayList<>();
                    for (JsonNode n : root.get("summary")) {
                        String text = n.asText("").trim();
                        if (!text.isEmpty()) points.add(text);
                        if (points.size() >= 3) break;
                    }
                    if (!points.isEmpty()) return points;
                }
            }
        }
        return List.of();
    }

    private String shorten(String text, int maxLen) {
        if (text == null) return "";
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() > maxLen ? normalized.substring(0, maxLen) + "..." : normalized;
    }
}
