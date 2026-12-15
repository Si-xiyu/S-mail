package com.smartmail.trigger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.trigger.entity.AgentTrigger;
import com.smartmail.trigger.mapper.AgentTriggerMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 触发引擎端到端契约：管理 CRUD、内置 Bot 唤醒（run 会话）、定时 hook、收信 hook、
 * Webhook 投递与 HMAC 签名、跨用户隔离。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-trigger-api;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-agent-trigger",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=false",
        "smartmail.agent-triggers.tick-ms=3600000"
})
@AutoConfigureMockMvc
class AgentTriggerApiTest {

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AgentTriggerService triggers;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    TransactionTemplate tx;

    @MockBean
    AiService aiService;

    private HttpServer webhookServer;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM bot_message");
        jdbc.update("DELETE FROM bot_session");
        jdbc.update("DELETE FROM agent_trigger");
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "SUCCEEDED",
                "answer", "已阅读触发事件并完成摘要。",
                "mode", "rules-fallback",
                "provider", "RULES",
                "model", "deterministic-rules-v2",
                "toolCalls", List.of(),
                "pendingActions", List.of()
        ));
    }

    @AfterEach
    void tearDown() {
        if (webhookServer != null) {
            webhookServer.stop(0);
            webhookServer = null;
        }
    }

    @Test
    void createsAndTestsABotTriggerAsARunSession() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");

        JsonNode created = create(token, Map.of(
                "name", "收信摘要",
                "triggerType", "MAIL_RECEIVED",
                "targetType", "BOT",
                "botId", "builtin-assistant",
                "enabled", true
        ));
        long triggerId = created.path("id").asLong();
        assertThat(created.path("secretConfigured").asBoolean()).isFalse();
        assertThat(created.path("enabled").asBoolean()).isTrue();

        http.perform(get("/api/v1/agent-triggers").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].name").value("收信摘要"));

        MvcResult tested = http.perform(post("/api/v1/agent-triggers/" + triggerId + "/test")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OK"))
                .andExpect(jsonPath("$.data.ok").value(true))
                .andReturn();
        JsonNode result = json.readTree(tested.getResponse().getContentAsString()).path("data");
        long sessionId = result.path("sessionId").asLong();
        assertThat(sessionId).isPositive();

        http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.kind").value("run"))
                .andExpect(jsonPath("$.data.messages.length()").value(2))
                .andExpect(jsonPath("$.data.messages[0].role").value("user"))
                .andExpect(jsonPath("$.data.messages[0].content").value(org.hamcrest.Matchers.containsString("手动测试")))
                .andExpect(jsonPath("$.data.messages[1].role").value("assistant"))
                .andExpect(jsonPath("$.data.messages[1].content").value("已阅读触发事件并完成摘要。"));

        http.perform(get("/api/v1/agent-triggers").header("Authorization", token))
                .andExpect(jsonPath("$.data[0].lastStatus").value("OK"))
                .andExpect(jsonPath("$.data[0].lastSessionId").value((int) sessionId));

        // 停用后仍然可以测试，但列表状态保留；删除后不可再访问。
        http.perform(patch("/api/v1/agent-triggers/" + triggerId)
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("enabled", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        http.perform(delete("/api/v1/agent-triggers/" + triggerId).header("Authorization", token))
                .andExpect(status().isOk());
        http.perform(post("/api/v1/agent-triggers/" + triggerId + "/test")
                        .header("Authorization", token))
                .andExpect(status().isNotFound());

        // 跨用户不可见。
        String other = login("teacher@smartmail.local");
        http.perform(get("/api/v1/agent-triggers").header("Authorization", other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void deliversSignedWebhookAndKeepsSecretWriteOnly() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> signature = new AtomicReference<>();
        AtomicReference<String> event = new AtomicReference<>();
        webhookServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        webhookServer.createContext("/hook", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            signature.set(exchange.getRequestHeaders().getFirst("X-SMail-Signature"));
            event.set(exchange.getRequestHeaders().getFirst("X-SMail-Event"));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        webhookServer.start();
        int port = webhookServer.getAddress().getPort();

        String token = login("demo@smartmail.local");
        JsonNode created = create(token, Map.of(
                "name", "本地 Agent",
                "triggerType", "MAIL_RECEIVED",
                "targetType", "WEBHOOK",
                "webhookUrl", "http://127.0.0.1:" + port + "/hook"
        ));
        long triggerId = created.path("id").asLong();
        String secret = created.path("webhookSecret").asText();
        assertThat(secret).startsWith("whsec_");
        assertThat(created.path("secretConfigured").asBoolean()).isTrue();

        http.perform(get("/api/v1/agent-triggers").header("Authorization", token))
                .andExpect(jsonPath("$.data[0].webhookSecret").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data[0].secretConfigured").value(true));

        http.perform(post("/api/v1/agent-triggers/" + triggerId + "/test")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OK"));

        assertThat(event.get()).isEqualTo("trigger.test");
        assertThat(body.get()).contains("trigger.test").contains("本地 Agent");
        assertThat(signature.get()).isEqualTo("sha256=" + WebhookDispatcher.sign(secret, body.get()));

        // URL 校验、SSRF 主机限制与跨用户保护。
        http.perform(post("/api/v1/agent-triggers")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "坏 URL",
                                "triggerType", "MAIL_RECEIVED",
                                "targetType", "WEBHOOK",
                                "webhookUrl", "file:///etc/passwd"))))
                .andExpect(status().isBadRequest());
        http.perform(post("/api/v1/agent-triggers")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "内网 SSRF",
                                "triggerType", "MAIL_RECEIVED",
                                "targetType", "WEBHOOK",
                                "webhookUrl", "http://10.0.0.1/hook"))))
                .andExpect(status().isBadRequest());
        long demoAccount = account(userId("demo@smartmail.local"), "trigger-owner-check@example.test");
        http.perform(post("/api/v1/agent-triggers")
                        .header("Authorization", login("teacher@smartmail.local"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "越权邮箱",
                                "triggerType", "MAIL_RECEIVED",
                                "targetType", "BOT",
                                "mailboxId", demoAccount))))
                .andExpect(status().isNotFound());
        http.perform(patch("/api/v1/agent-triggers/" + triggerId)
                        .header("Authorization", login("teacher@smartmail.local"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("name", "hijack"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void botDisabledIsNotReportedAsOk() throws Exception {
        String token = login("demo@smartmail.local");
        JsonNode created = create(token, Map.of(
                "name", "AI 关闭", "triggerType", "MAIL_RECEIVED", "targetType", "BOT"));
        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "DISABLED",
                "answer", "AI 插件当前已关闭，基础邮件模式仍可正常使用。"
        ));
        http.perform(post("/api/v1/agent-triggers/" + created.path("id").asLong() + "/test")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(false))
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
    }

    @Test
    void staleMailFromBackfillDoesNotWakeTriggers() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        create(token, Map.of(
                "name", "历史邮件去噪", "triggerType", "MAIL_RECEIVED", "targetType", "BOT"));

        // 首次同步/重建缓存会把旧邮件当新邮件入库；超过窗口的事件必须被忽略。
        tx.executeWithoutResult(status -> events.publishEvent(AgentTriggerEvent.mail(
                userId, 1L, "old@example.test", null, null,
                "Two hours old", "sender@example.test", "INBOX",
                LocalDateTime.now().minusHours(2))));
        Thread.sleep(1200);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_session WHERE user_id=? AND kind='run'",
                Integer.class, userId)).isZero();
    }

    @Test
    void queuedWebhookIsSkippedAfterDisableDeleteOrTargetChange() {
        AgentTriggerMapper mapper = mock(AgentTriggerMapper.class);
        WebhookDispatcher webhooks = mock(WebhookDispatcher.class);
        AtomicReference<Runnable> queued = new AtomicReference<>();
        AgentTriggerService service = new AgentTriggerService(
                mapper, null, null, webhooks, queued::set, null, null, 60, "");
        AgentTrigger original = new AgentTrigger();
        original.setId(10L);
        original.setEnabled(true);
        original.setTriggerType(AgentTrigger.TYPE_MAIL_RECEIVED);
        original.setTargetType(AgentTrigger.TARGET_WEBHOOK);
        original.setWebhookUrl("http://localhost:8799/old");
        when(mapper.selectList(any())).thenReturn(List.of(original));

        AgentTrigger current = new AgentTrigger();
        current.setTriggerType(original.getTriggerType());
        current.setTargetType(original.getTargetType());
        current.setWebhookUrl(original.getWebhookUrl());
        current.setEnabled(false);
        AgentTriggerEvent event = AgentTriggerEvent.mail(
                1L, 2L, "owner@example.test", 3L, 4L, "Subject", "sender@example.test",
                "INBOX", LocalDateTime.now());

        when(mapper.selectById(10L)).thenReturn(null);
        service.onMailReceived(event);
        queued.getAndSet(null).run();

        when(mapper.selectById(10L)).thenReturn(current);
        service.onMailReceived(event);
        queued.getAndSet(null).run();

        current.setEnabled(true);
        current.setWebhookUrl("http://localhost:8799/new");
        service.onMailReceived(event);
        queued.getAndSet(null).run();

        verifyNoInteractions(webhooks);
    }

    @Test
    void manualTestDoesNotAdvanceScheduledCursor() throws Exception {
        String token = login("demo@smartmail.local");
        long triggerId = create(token, Map.of(
                "name", "定时测试", "triggerType", "SCHEDULE", "targetType", "BOT",
                "cronExpression", "0 * * * * *"
        )).path("id").asLong();

        http.perform(post("/api/v1/agent-triggers/" + triggerId + "/test").header("Authorization", token))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT last_fired_at FROM agent_trigger WHERE id=?",
                LocalDateTime.class, triggerId)).isNull();
    }

    @Test
    void scheduledHookWakesTheBotOncePerCronWindow() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "trigger-schedule@example.test");
        long mail = message(userId, "Scheduled unread", "Please review before noon.");
        item(userId, mail, account, "trigger-schedule@example.test");
        JsonNode created = create(token, Map.of(
                "name", "每分钟摘要",
                "triggerType", "SCHEDULE",
                "targetType", "BOT",
                "cronExpression", "* * * * * *"
        ));
        long triggerId = created.path("id").asLong();
        jdbc.update("UPDATE agent_trigger SET created_at=?, last_fired_at=NULL WHERE id=?",
                LocalDateTime.now().minusSeconds(2), triggerId);

        triggers.tick();
        long sessionId = waitForRunSession(userId, 5000);
        assertThat(sessionId).isPositive();
        waitForStatus(triggerId, "OK", 5000);

        http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.kind").value("run"))
                .andExpect(jsonPath("$.data.messages[0].content")
                        .value(org.hamcrest.Matchers.containsString("定时任务")))
                // 定时唤醒会带上最近一封未读邮件，而不是让规则引擎拿整段提示去搜。
                .andExpect(jsonPath("$.data.messages[0].content")
                        .value(org.hamcrest.Matchers.containsString("Scheduled unread")))
                .andExpect(jsonPath("$.data.messages[0].content")
                        .value(org.hamcrest.Matchers.containsString("sender@example.test")));
    }

    @Test
    void mailReceivedHookFiresAfterCommitAndWakesBotWithTheMail() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "trigger-mail@example.test");
        long mail = message(userId, "需要处理的来信", "请确认预算。");
        long item = item(userId, mail, account, "trigger-mail@example.test");

        create(token, Map.of(
                "name", "来信即唤醒",
                "triggerType", "MAIL_RECEIVED",
                "targetType", "BOT"
        ));

        // 在事务内发布，验证只在提交后才唤醒 Bot。
        tx.executeWithoutResult(status -> events.publishEvent(AgentTriggerEvent.mail(
                userId, account, "trigger-mail@example.test", item, mail,
                "需要处理的来信", "sender@example.test", "INBOX", LocalDateTime.now())));

        long sessionId = waitForRunSession(userId, 5000);
        http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.messages[0].content")
                        .value(org.hamcrest.Matchers.containsString("需要处理的来信")))
                .andExpect(jsonPath("$.data.messages[0].content")
                        .value(org.hamcrest.Matchers.containsString("sender@example.test")));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_trigger WHERE last_session_id=?", Integer.class, sessionId))
                .isEqualTo(1);
    }

    private JsonNode create(String token, Map<String, Object> body) throws Exception {
        MvcResult result = http.perform(post("/api/v1/agent-triggers")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private long waitForRunSession(long userId, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            // 会话行先于消息落库；等到一轮 user+assistant 都写完再断言内容。
            List<Long> ids = jdbc.queryForList("""
                    SELECT s.id FROM bot_session s
                    WHERE s.user_id=? AND s.kind='run'
                      AND (SELECT COUNT(*) FROM bot_message m WHERE m.session_id=s.id) >= 2
                    ORDER BY s.id DESC
                    """, Long.class, userId);
            if (!ids.isEmpty()) {
                return ids.get(0);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Bot run session was not created within " + timeoutMs + "ms");
    }

    private void waitForStatus(long triggerId, String expected, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            String status = jdbc.queryForObject("SELECT last_status FROM agent_trigger WHERE id=?",
                    String.class, triggerId);
            if (expected.equals(status)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("trigger status did not reach " + expected);
    }

    private String login(String email) throws Exception {
        MvcResult result = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString())
                .path("data").path("token").asText();
    }

    private long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM sys_user WHERE email = ?", Long.class, email);
    }

    private long account(long userId, String email) {
        jdbc.update("INSERT INTO mail_account(user_id, provider, email) VALUES(?, 'PROJECT', ?)", userId, email);
        return jdbc.queryForObject("SELECT id FROM mail_account WHERE user_id=? AND email=?", Long.class, userId, email);
    }

    private long message(long senderId, String subject, String body) {
        String messageNo = "SM-TRIGGER-" + System.nanoTime();
        jdbc.update("""
                INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text,
                                         has_attachment, sent_at, created_at)
                VALUES(?, ?, ?, ?, ?, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, messageNo, senderId, "sender@example.test", subject, body);
        return jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
    }

    private long item(long userId, long mailId, long accountId, String accountEmail) {
        jdbc.update("""
                INSERT INTO mailbox_item(user_id, mail_id, folder, account_id, account_email,
                                         read_flag, star_flag, deleted_flag, priority, received_at, updated_at)
                VALUES(?, ?, 'INBOX', ?, ?, FALSE, FALSE, FALSE, 'NORMAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, mailId, accountId, accountEmail);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=? AND user_id=?",
                Long.class, mailId, userId);
    }
}
