package com.smartmail.trigger;

import com.smartmail.ai.dto.AgentChatRequest;
import com.smartmail.ai.dto.AgentChatResponse;
import com.smartmail.ai.service.AgentFacadeService;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.service.BotCatalog;
import com.smartmail.bot.service.BotSessionService;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.trigger.dto.TriggerFireResult;
import com.smartmail.trigger.entity.AgentTrigger;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 唤醒内置 Bot：创建 kind=run 的会话，写入触发原因，再走正常的 Bot 对话链路
 * （Core → Python Agent 插件 → 规则回退）。失败时把错误写进 run 会话，保证
 * 触发有可观察结果，而不是静默丢失。
 */
@Component
public class BotTriggerRunner {

    private static final Logger log = LoggerFactory.getLogger(BotTriggerRunner.class);

    private final BotSessionService sessions;
    private final AgentFacadeService facade;
    private final BotCatalog catalog;
    private final MailboxItemMapper items;
    private final MailMessageMapper messages;

    public BotTriggerRunner(BotSessionService sessions, AgentFacadeService facade, BotCatalog catalog,
                            MailboxItemMapper items, MailMessageMapper messages) {
        this.sessions = sessions;
        this.facade = facade;
        this.catalog = catalog;
        this.items = items;
        this.messages = messages;
    }

    public TriggerFireResult run(AgentTrigger trigger, AgentTriggerEvent event) {
        String botId = trigger.getBotId() == null || trigger.getBotId().isBlank()
                ? BotCatalog.BUILTIN_BOT_ID : trigger.getBotId();
        catalog.require(botId);
        BotSession session = sessions.createRunSession(trigger.getUserId(), botId,
                "自动运行：" + trigger.getName());

        MailboxItem latestUnread = "SCHEDULE".equals(event.type())
                ? latestUnread(trigger.getUserId(), trigger.getMailboxId()) : null;
        long unreadCount = "SCHEDULE".equals(event.type())
                ? countUnread(trigger.getUserId(), trigger.getMailboxId()) : 0;
        String prompt = prompt(trigger, event, unreadCount, latestUnread);
        Long itemId = event.itemId() != null ? event.itemId()
                : latestUnread == null ? null : latestUnread.getId();
        String scope = itemId != null ? "CURRENT_MAIL" : "GLOBAL";

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("triggerId", trigger.getId());
        context.put("triggerType", trigger.getTriggerType());
        if (itemId != null) {
            context.put("mailItemId", itemId);
        }
        if ("SCHEDULE".equals(event.type())) {
            context.put("unreadCount", unreadCount);
        }

        UserContext.set(new CurrentUser(trigger.getUserId(),
                event.mailboxAddress(), "agent-trigger"));
        try {
            AgentChatResponse response = facade.chat(new AgentChatRequest(
                    "trigger_" + UUID.randomUUID().toString().substring(0, 8),
                    scope,
                    prompt,
                    itemId,
                    context,
                    session.getId()
            ));
            String status = response.status() == null ? "SUCCEEDED" : response.status();
            boolean ok = "SUCCEEDED".equalsIgnoreCase(status);
            return new TriggerFireResult(ok, ok ? "OK" : status.toUpperCase(java.util.Locale.ROOT),
                    session.getId(), summary(response));
        } catch (Exception ex) {
            log.warn("内置 Bot 自动运行失败, triggerId={}, sessionId={}", trigger.getId(), session.getId(), ex);
            try {
                sessions.persistRound(trigger.getUserId(), session.getId(), prompt, null,
                        "自动运行失败：" + abbreviate(ex.getMessage(), 300), List.of());
            } catch (Exception persistFailure) {
                log.warn("自动运行失败信息落库失败, sessionId={}", session.getId(), persistFailure);
            }
            return new TriggerFireResult(false, "FAILED", session.getId(),
                    abbreviate("内置 Bot 运行失败：" + ex.getMessage(), 400));
        } finally {
            UserContext.clear();
        }
    }

    private String prompt(AgentTrigger trigger, AgentTriggerEvent event, long unreadCount,
                          MailboxItem latestUnread) {
        if ("MAIL_RECEIVED".equals(event.type())) {
            return "自动触发（收到新邮件）：来自 " + safe(event.sender())
                    + "，主题「" + safe(event.subject()) + "」。"
                    + "请阅读这封邮件，用一句话摘要，并判断是否需要人工处理。";
        }
        if ("SCHEDULE".equals(event.type())) {
            if (latestUnread == null) {
                return "自动触发（定时任务「" + trigger.getName() + "」）：当前收件箱没有未读邮件，"
                        + "请回复一句话确认巡检正常。";
            }
            MailMessage latest = latestUnread.getMailId() == null
                    ? null : messages.selectById(latestUnread.getMailId());
            String sender = latest == null ? "(未知发件人)" : safe(latest.getSenderEmail());
            String subject = latest == null ? "(未知主题)" : safe(latest.getSubject());
            return "自动触发（定时任务「" + trigger.getName() + "」）：当前收件箱有 " + unreadCount
                    + " 封未读邮件。最近一封来自 " + sender + "，主题「" + subject + "」。"
                    + "请摘要这封邮件，并判断是否需要人工处理。";
        }
        return "自动触发（手动测试「" + trigger.getName() + "」）：请回复一句话确认触发链路正常。";
    }

    private MailboxItem latestUnread(Long userId, Long mailboxId) {
        QueryWrapper<MailboxItem> query = new QueryWrapper<MailboxItem>()
                .eq("user_id", userId)
                .eq("folder", "INBOX")
                .eq("read_flag", false)
                .eq("deleted_flag", false);
        if (mailboxId != null) {
            query.eq("account_id", mailboxId);
        }
        return items.selectOne(query.orderByDesc("received_at").orderByDesc("id").last("LIMIT 1"));
    }

    private long countUnread(Long userId, Long mailboxId) {
        QueryWrapper<MailboxItem> query = new QueryWrapper<MailboxItem>()
                .eq("user_id", userId)
                .eq("folder", "INBOX")
                .eq("read_flag", false)
                .eq("deleted_flag", false);
        if (mailboxId != null) {
            query.eq("account_id", mailboxId);
        }
        Long count = items.selectCount(query);
        return count == null ? 0 : count;
    }

    private String summary(AgentChatResponse response) {
        String status = response.status() == null ? "OK" : response.status();
        String answer = response.answer() == null || response.answer().isBlank()
                ? "（无回复内容）" : response.answer();
        return abbreviate("内置 Bot " + status + "：" + answer, 400);
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "(未知)" : value;
    }

    private static String abbreviate(String value, int max) {
        if (value == null) {
            return "";
        }
        String normalized = value.strip().replaceAll("\\s+", " ");
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }
}
