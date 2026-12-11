package com.smartmail.trigger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.trigger.dto.TriggerFireResult;
import com.smartmail.trigger.entity.AgentTrigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 把触发事件 POST 给本地外部 Agent。请求体是稳定的事件 JSON，签名头
 * {@code X-SMail-Signature: sha256=<hex>} 对原始请求体做 HMAC-SHA256，
 * 外部 Agent 验签后再用自己持有的 Key 调用 Core REST/MCP 读信或回信。
 *
 * <p>这里不携带 Agent Key，也不携带上游邮箱凭证；Key 由外部 Agent 自己保存。</p>
 */
@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    private final ObjectMapper json;
    private final HttpClient client;
    private final Duration timeout;

    public WebhookDispatcher(ObjectMapper json,
                             @Value("${smartmail.agent-triggers.webhook-timeout-ms:5000}") long timeoutMs) {
        this.json = json;
        this.timeout = Duration.ofMillis(Math.max(500, timeoutMs));
        this.client = HttpClient.newBuilder().connectTimeout(this.timeout).build();
    }

    public TriggerFireResult dispatch(AgentTrigger trigger, AgentTriggerEvent event) {
        String url = trigger.getWebhookUrl();
        if (url == null || url.isBlank()) {
            return TriggerFireResult.failed("Webhook URL 未配置");
        }
        String deliveryId = UUID.randomUUID().toString();
        String body;
        try {
            body = json.writeValueAsString(payload(trigger, event, deliveryId));
        } catch (Exception ex) {
            return TriggerFireResult.failed("Webhook 事件序列化失败：" + ex.getMessage());
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("User-Agent", "SMail-Core/1.0")
                .header("X-SMail-Event", eventName(event))
                .header("X-SMail-Delivery", deliveryId)
                .header("X-SMail-Trigger", String.valueOf(trigger.getId()))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (trigger.getWebhookSecret() != null && !trigger.getWebhookSecret().isBlank()) {
            builder.header("X-SMail-Signature", "sha256=" + sign(trigger.getWebhookSecret(), body));
        }

        try {
            HttpResponse<String> response = client.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 == 2) {
                return TriggerFireResult.ok(null,
                        "Webhook 已送达（HTTP " + response.statusCode() + "，" + deliveryId + "）");
            }
            return TriggerFireResult.failed("Webhook 返回 HTTP " + response.statusCode()
                    + "（" + deliveryId + "）");
        } catch (Exception ex) {
            // URL 可能包含 userinfo/query token，日志只保留触发器 ID。
            log.warn("Webhook 投递失败, triggerId={}, error={}", trigger.getId(), ex.getClass().getSimpleName());
            return TriggerFireResult.failed("Webhook 投递失败：" + ex.getClass().getSimpleName()
                    + " " + ex.getMessage());
        }
    }

    private Map<String, Object> payload(AgentTrigger trigger, AgentTriggerEvent event, String deliveryId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", eventName(event));
        payload.put("deliveryId", deliveryId);
        payload.put("occurredAt", LocalDateTime.now());

        Map<String, Object> triggerInfo = new LinkedHashMap<>();
        triggerInfo.put("id", trigger.getId());
        triggerInfo.put("name", trigger.getName());
        triggerInfo.put("type", trigger.getTriggerType());
        payload.put("trigger", triggerInfo);

        if (event.mailboxId() != null) {
            Map<String, Object> mailbox = new LinkedHashMap<>();
            mailbox.put("id", event.mailboxId());
            mailbox.put("address", event.mailboxAddress());
            payload.put("mailbox", mailbox);
        }
        if (event.itemId() != null) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("itemId", event.itemId());
            message.put("mailId", event.mailId());
            message.put("subject", event.subject());
            message.put("sender", event.sender());
            message.put("folder", event.folder());
            message.put("receivedAt", event.receivedAt());
            payload.put("message", message);
        }
        if (event.cronExpression() != null) {
            payload.put("schedule", Map.of("cron", event.cronExpression()));
        }
        return payload;
    }

    private String eventName(AgentTriggerEvent event) {
        if ("MAIL_RECEIVED".equals(event.type())) {
            return "mail.received";
        }
        if ("SCHEDULE".equals(event.type())) {
            return "schedule.tick";
        }
        return "trigger.test";
    }

    public static String sign(String secret, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("无法计算 Webhook 签名", ex);
        }
    }
}
