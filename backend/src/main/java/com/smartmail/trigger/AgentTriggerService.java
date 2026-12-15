package com.smartmail.trigger;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.smartmail.agentkey.service.AgentAccessAuditService;
import com.smartmail.agentkey.service.MailboxDirectory;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.bot.service.BotCatalog;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.trigger.dto.AgentTriggerRequest;
import com.smartmail.trigger.dto.AgentTriggerView;
import com.smartmail.trigger.dto.TriggerFireResult;
import com.smartmail.trigger.entity.AgentTrigger;
import com.smartmail.trigger.mapper.AgentTriggerMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 触发器的管理与执行。
 *
 * <ul>
 *   <li>收信：{@code ProviderMailService} 在入库新 INBOX 邮件后发布事务事件，提交后
 *       这里按用户/邮箱过滤并异步唤醒 Bot 或投递 Webhook。</li>
 *   <li>定时：{@code @Scheduled} 轮询 enabled 的 SCHEDULE 触发器，用 Spring
 *       {@link CronExpression} 判断是否到期；到期先原子地推进 last_fired_at，再异步执行。</li>
 *   <li>测试：管理接口可同步触发一次，便于本地演示和排障。</li>
 * </ul>
 */
@Service
public class AgentTriggerService {

    private static final Logger log = LoggerFactory.getLogger(AgentTriggerService.class);
    private static final int NAME_MAX = 80;
    private static final int DETAIL_MAX = 500;

    private final AgentTriggerMapper mapper;
    private final BotCatalog catalog;
    private final BotTriggerRunner botRunner;
    private final WebhookDispatcher webhooks;
    private final Executor executor;
    private final MailboxDirectory mailboxes;
    private final AgentAccessAuditService audit;
    private final long mailMaxAgeMinutes;
    private final Set<String> webhookAllowedHosts;
    private final SecureRandom random = new SecureRandom();

    public AgentTriggerService(AgentTriggerMapper mapper,
                               BotCatalog catalog,
                               BotTriggerRunner botRunner,
                               WebhookDispatcher webhooks,
                               @Qualifier("agentTriggerExecutor") Executor executor,
                               MailboxDirectory mailboxes,
                               AgentAccessAuditService audit,
                               @Value("${smartmail.agent-triggers.mail-max-age-minutes:60}")
                               long mailMaxAgeMinutes,
                               @Value("${smartmail.agent-triggers.webhook-allowed-hosts:}")
                               String webhookAllowedHosts) {
        this.mapper = mapper;
        this.catalog = catalog;
        this.botRunner = botRunner;
        this.webhooks = webhooks;
        this.executor = executor;
        this.mailboxes = mailboxes;
        this.audit = audit;
        this.mailMaxAgeMinutes = Math.max(0, mailMaxAgeMinutes);
        this.webhookAllowedHosts = parseHosts(webhookAllowedHosts);
    }

    public List<AgentTriggerView> list(Long userId) {
        return mapper.selectList(new QueryWrapper<AgentTrigger>()
                        .eq("user_id", userId)
                        .orderByDesc("id"))
                .stream()
                .map(trigger -> view(trigger, null))
                .toList();
    }

    public AgentTriggerView create(Long userId, AgentTriggerRequest request) {
        if (request == null) {
            throw new BusinessException(400, "缺少触发器配置");
        }
        AgentTrigger trigger = new AgentTrigger();
        trigger.setUserId(userId);
        trigger.setName(request.name());
        trigger.setTriggerType(normalizeType(request.triggerType()));
        trigger.setTargetType(normalizeTarget(request.targetType()));
        trigger.setBotId(trim(request.botId()));
        trigger.setWebhookUrl(trim(request.webhookUrl()));
        trigger.setCronExpression(trim(request.cronExpression()));
        trigger.setMailboxId(request.mailboxId());
        trigger.setEnabled(request.enabled() == null ? Boolean.TRUE : request.enabled());

        String oneTimeSecret = null;
        if (AgentTrigger.TARGET_WEBHOOK.equals(trigger.getTargetType())) {
            oneTimeSecret = trim(request.webhookSecret());
            if (oneTimeSecret == null) {
                oneTimeSecret = generateSecret();
            }
            trigger.setWebhookSecret(oneTimeSecret);
        }
        LocalDateTime now = LocalDateTime.now();
        trigger.setCreatedAt(now);
        trigger.setUpdatedAt(now);
        validate(trigger);
        mapper.insert(trigger);
        return view(trigger, oneTimeSecret);
    }

    public AgentTriggerView update(Long userId, Long triggerId, AgentTriggerRequest request) {
        if (request == null) {
            throw new BusinessException(400, "缺少触发器配置");
        }
        AgentTrigger trigger = requireOwned(userId, triggerId);
        if (request.name() != null) {
            trigger.setName(request.name());
        }
        if (request.triggerType() != null) {
            trigger.setTriggerType(normalizeType(request.triggerType()));
        }
        if (request.targetType() != null) {
            trigger.setTargetType(normalizeTarget(request.targetType()));
        }
        if (request.botId() != null) {
            trigger.setBotId(trim(request.botId()));
        }
        if (request.webhookUrl() != null) {
            trigger.setWebhookUrl(trim(request.webhookUrl()));
        }
        if (request.cronExpression() != null) {
            trigger.setCronExpression(trim(request.cronExpression()));
        }
        if (request.mailboxId() != null) {
            trigger.setMailboxId(request.mailboxId());
        }
        if (request.enabled() != null) {
            trigger.setEnabled(request.enabled());
        }
        if (request.webhookSecret() != null && !request.webhookSecret().isBlank()) {
            trigger.setWebhookSecret(request.webhookSecret().trim());
        }
        String oneTimeSecret = null;
        if (AgentTrigger.TARGET_BOT.equals(trigger.getTargetType())) {
            trigger.setWebhookUrl(null);
            trigger.setWebhookSecret(null);
        } else if (AgentTrigger.TARGET_WEBHOOK.equals(trigger.getTargetType())) {
            trigger.setBotId(null);
            if (trigger.getWebhookSecret() == null || trigger.getWebhookSecret().isBlank()) {
                oneTimeSecret = generateSecret();
                trigger.setWebhookSecret(oneTimeSecret);
            }
        }
        validate(trigger);
        trigger.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(trigger);
        return view(trigger, oneTimeSecret);
    }

    public void delete(Long userId, Long triggerId) {
        AgentTrigger trigger = requireOwned(userId, triggerId);
        mapper.deleteById(trigger.getId());
    }

    /**
     * 同步执行一次测试触发，返回真实结果。用于管理界面的「测试」按钮和本地演示。
     */
    public TriggerFireResult test(Long userId, Long triggerId) {
        AgentTrigger trigger = requireOwned(userId, triggerId);
        return fireNow(trigger, AgentTriggerEvent.test(userId));
    }

    /**
     * 收信 hook：邮件事务提交后才触发，避免同步/回滚中的半成品邮件唤醒 Bot。
     * 每个匹配的触发器在独立线程执行，读取邮件或投递 Webhook 都不阻塞同步线程。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMailReceived(AgentTriggerEvent event) {
        if (event == null || !AgentTriggerEventType.MAIL_RECEIVED.equals(event.type())) {
            return;
        }
        // 首次同步、授权变更重建缓存或长时间离线后的追平会把历史邮件当作“新邮件”
        // 批量入库。只对足够新的邮件触发，避免一次性唤醒成百上千个 run/Webhook。
        if (mailMaxAgeMinutes > 0 && event.receivedAt() != null
                && event.receivedAt().isBefore(LocalDateTime.now().minusMinutes(mailMaxAgeMinutes))) {
            log.debug("跳过历史邮件触发, userId={}, itemId={}, receivedAt={}",
                    event.userId(), event.itemId(), event.receivedAt());
            return;
        }
        List<AgentTrigger> triggers = mapper.selectList(new QueryWrapper<AgentTrigger>()
                .eq("user_id", event.userId())
                .eq("trigger_type", AgentTrigger.TYPE_MAIL_RECEIVED)
                .eq("enabled", true));
        for (AgentTrigger trigger : triggers) {
            if (trigger.getMailboxId() != null && !trigger.getMailboxId().equals(event.mailboxId())) {
                continue;
            }
            submit(trigger, event);
        }
    }

    /**
     * 定时 hook：每 15 秒检查一次到期触发器。先用条件更新原子抢占 last_fired_at，
     * 抢占成功才异步执行，避免多实例或 tick 重叠时同一 cron 周期重复唤醒。
     */
    @Scheduled(fixedDelayString = "${smartmail.agent-triggers.tick-ms:15000}")
    public void tick() {
        LocalDateTime now = LocalDateTime.now();
        List<AgentTrigger> triggers = mapper.selectList(new QueryWrapper<AgentTrigger>()
                .eq("trigger_type", AgentTrigger.TYPE_SCHEDULE)
                .eq("enabled", true));
        for (AgentTrigger trigger : triggers) {
            try {
                if (trigger.getCronExpression() == null || trigger.getCronExpression().isBlank()) {
                    markStatus(trigger.getId(), "ERROR", "定时触发器缺少 cron 表达式", null, false);
                    continue;
                }
                CronExpression cron = CronExpression.parse(trigger.getCronExpression());
                LocalDateTime base = trigger.getLastFiredAt() != null
                        ? trigger.getLastFiredAt() : trigger.getCreatedAt();
                LocalDateTime next = cron.next(base);
                if (next != null && !next.isAfter(now) && claimScheduled(trigger, now)) {
                    submit(trigger, AgentTriggerEvent.schedule(trigger.getUserId(), trigger.getCronExpression()));
                }
            } catch (Exception ex) {
                markStatus(trigger.getId(), "ERROR", "cron 表达式无效：" + ex.getMessage(), null, false);
            }
        }
    }

    private boolean claimScheduled(AgentTrigger trigger, LocalDateTime now) {
        UpdateWrapper<AgentTrigger> update = new UpdateWrapper<AgentTrigger>()
                .eq("id", trigger.getId())
                .eq("enabled", true)
                .eq("trigger_type", AgentTrigger.TYPE_SCHEDULE)
                .eq("cron_expression", trigger.getCronExpression());
        if (trigger.getLastFiredAt() == null) {
            update.isNull("last_fired_at");
        } else {
            update.eq("last_fired_at", trigger.getLastFiredAt());
        }
        update.set("last_fired_at", now)
                .set("last_status", "RUNNING")
                .set("last_detail", "定时触发中")
                .set("updated_at", now);
        return mapper.update(null, update) > 0;
    }

    public TriggerFireResult fireNow(AgentTrigger trigger, AgentTriggerEvent event) {
        TriggerFireResult result;
        try {
            result = execute(trigger, event);
        } catch (Exception ex) {
            log.warn("触发器执行失败, triggerId={}, type={}", trigger.getId(), event.type(), ex);
            result = TriggerFireResult.failed("触发器执行失败：" + ex.getMessage());
        }
        markStatus(trigger.getId(), result.status(), result.detail(), result.sessionId(),
                AgentTriggerEventType.MAIL_RECEIVED.equals(event.type()));
        audit.record(null, trigger.getUserId(),
                trigger.getMailboxId() == null ? null : "ACCOUNT",
                trigger.getMailboxId(),
                "trigger:" + trigger.getId(),
                "TRIGGER_FIRE",
                "trigger:" + trigger.getId() + "/" + event.type(),
                result.ok(), result.detail(), null);
        return result;
    }

    private TriggerFireResult execute(AgentTrigger trigger, AgentTriggerEvent event) {
        if (AgentTrigger.TARGET_BOT.equals(trigger.getTargetType())) {
            return botRunner.run(trigger, event);
        }
        if (AgentTrigger.TARGET_WEBHOOK.equals(trigger.getTargetType())) {
            return webhooks.dispatch(trigger, event);
        }
        return TriggerFireResult.failed("未知触发目标：" + trigger.getTargetType());
    }

    private void submit(AgentTrigger trigger, AgentTriggerEvent event) {
        Runnable task = () -> {
            try {
                AgentTrigger current = mapper.selectById(trigger.getId());
                if (current != null && Boolean.TRUE.equals(current.getEnabled())
                        && Objects.equals(current.getTriggerType(), trigger.getTriggerType())
                        && Objects.equals(current.getTargetType(), trigger.getTargetType())
                        && Objects.equals(current.getMailboxId(), trigger.getMailboxId())
                        && Objects.equals(current.getCronExpression(), trigger.getCronExpression())
                        && Objects.equals(current.getBotId(), trigger.getBotId())
                        && Objects.equals(current.getWebhookUrl(), trigger.getWebhookUrl())
                        && Objects.equals(current.getWebhookSecret(), trigger.getWebhookSecret())) {
                    fireNow(current, event);
                }
            } catch (Exception ex) {
                log.warn("异步触发器执行异常, triggerId={}", trigger.getId(), ex);
            }
        };
        try {
            executor.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            // 线程池已关闭或拒绝任务时，不能把异常抛回 AFTER_COMMIT 回调，
            // 否则已提交的邮件同步会被误判为失败。改为当前线程执行一次。
            log.warn("触发器线程池拒绝任务，改为同步执行, triggerId={}", trigger.getId(), ex);
            task.run();
        }
    }

    private AgentTrigger requireOwned(Long userId, Long triggerId) {
        AgentTrigger trigger = triggerId == null ? null : mapper.selectById(triggerId);
        if (trigger == null || !userId.equals(trigger.getUserId())) {
            throw new BusinessException(404, "触发器不存在或无权访问");
        }
        return trigger;
    }

    private void validate(AgentTrigger trigger) {
        if (trigger.getName() == null || trigger.getName().isBlank()) {
            throw new BusinessException(400, "触发器名称不能为空");
        }
        trigger.setName(trigger.getName().trim());
        if (trigger.getName().length() > NAME_MAX) {
            throw new BusinessException(400, "触发器名称不能超过 " + NAME_MAX + " 个字符");
        }
        if (!AgentTrigger.TYPE_MAIL_RECEIVED.equals(trigger.getTriggerType())
                && !AgentTrigger.TYPE_SCHEDULE.equals(trigger.getTriggerType())) {
            throw new BusinessException(400, "triggerType 只能是 MAIL_RECEIVED 或 SCHEDULE");
        }
        if (!AgentTrigger.TARGET_BOT.equals(trigger.getTargetType())
                && !AgentTrigger.TARGET_WEBHOOK.equals(trigger.getTargetType())) {
            throw new BusinessException(400, "targetType 只能是 BOT 或 WEBHOOK");
        }
        if (trigger.getMailboxId() != null) {
            mailboxes.findOwned(trigger.getUserId(), MailboxRef.account(trigger.getMailboxId()))
                    .orElseThrow(() -> new BusinessException(404, "触发器绑定的邮箱不存在或无权访问"));
        }
        if (AgentTrigger.TYPE_SCHEDULE.equals(trigger.getTriggerType())) {
            if (trigger.getCronExpression() == null || trigger.getCronExpression().isBlank()) {
                throw new BusinessException(400, "定时触发器必须提供 6 段 cron 表达式");
            }
            try {
                CronExpression.parse(trigger.getCronExpression());
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(400, "cron 表达式无效：" + ex.getMessage());
            }
        } else {
            trigger.setCronExpression(null);
        }
        if (AgentTrigger.TARGET_BOT.equals(trigger.getTargetType())) {
            if (trigger.getBotId() == null || trigger.getBotId().isBlank()) {
                trigger.setBotId(BotCatalog.BUILTIN_BOT_ID);
            }
            catalog.require(trigger.getBotId());
            trigger.setWebhookUrl(null);
            trigger.setWebhookSecret(null);
        } else {
            if (trigger.getWebhookUrl() == null || trigger.getWebhookUrl().isBlank()) {
                throw new BusinessException(400, "Webhook 触发器必须提供 webhookUrl");
            }
            URI uri;
            try {
                uri = URI.create(trigger.getWebhookUrl());
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(400, "webhookUrl 不是合法 URL");
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new BusinessException(400, "webhookUrl 只支持 http/https");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new BusinessException(400, "webhookUrl 缺少主机名");
            }
            String host = normalizeHost(uri.getHost());
            if (!isAllowedWebhookHost(host)) {
                throw new BusinessException(400,
                        "webhookUrl 主机不在允许列表；默认只允许回环地址，其他主机需配置 "
                                + "smartmail.agent-triggers.webhook-allowed-hosts");
            }
        }
    }

    private boolean isAllowedWebhookHost(String host) {
        if ("localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host)
                || "0:0:0:0:0:0:0:1".equals(host)) {
            return true;
        }
        return webhookAllowedHosts.contains(host);
    }

    private static String normalizeHost(String host) {
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static Set<String> parseHosts(String raw) {
        Set<String> hosts = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return hosts;
        }
        for (String part : Arrays.asList(raw.split(","))) {
            String host = normalizeHost(part);
            if (!host.isEmpty()) {
                hosts.add(host);
            }
        }
        return hosts;
    }

    private void markStatus(Long triggerId, String status, String detail, Long sessionId, boolean updateFiredAt) {
        UpdateWrapper<AgentTrigger> update = new UpdateWrapper<AgentTrigger>()
                .eq("id", triggerId)
                .set("last_status", status)
                .set("last_detail", truncate(detail, DETAIL_MAX))
                .set("updated_at", LocalDateTime.now());
        if (updateFiredAt) {
            update.set("last_fired_at", LocalDateTime.now());
        }
        if (sessionId != null) {
            update.set("last_session_id", sessionId);
        }
        mapper.update(null, update);
    }

    private AgentTriggerView view(AgentTrigger trigger, String oneTimeSecret) {
        return new AgentTriggerView(
                trigger.getId(),
                trigger.getName(),
                trigger.getTriggerType(),
                trigger.getTargetType(),
                trigger.getBotId(),
                trigger.getWebhookUrl(),
                oneTimeSecret,
                trigger.getWebhookSecret() != null && !trigger.getWebhookSecret().isBlank(),
                trigger.getCronExpression(),
                trigger.getMailboxId(),
                Boolean.TRUE.equals(trigger.getEnabled()),
                trigger.getLastFiredAt(),
                trigger.getLastStatus(),
                trigger.getLastDetail(),
                trigger.getLastSessionId(),
                trigger.getCreatedAt(),
                trigger.getUpdatedAt()
        );
    }

    private String normalizeType(String raw) {
        String value = trim(raw);
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private String normalizeTarget(String raw) {
        String value = trim(raw);
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String generateSecret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
