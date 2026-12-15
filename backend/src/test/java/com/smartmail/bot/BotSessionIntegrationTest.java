package com.smartmail.bot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.ai.service.AiService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bot-sessions;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-bot-sessions",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class BotSessionIntegrationTest {

    private static final String ASSISTANT_ANSWER = "这是内置助手的回复。";

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;
    @MockBean
    AiService aiService;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM bot_message");
        jdbc.update("DELETE FROM bot_session");
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "SUCCEEDED",
                "answer", ASSISTANT_ANSWER,
                "mode", "rules-fallback",
                "provider", "RULES",
                "model", "deterministic-rules-v2",
                "toolCalls", List.of(Map.of("tool", "rag_tool", "status", "SUCCEEDED")),
                "pendingActions", List.of()
        ));
    }

    @Test
    void botsListCreateAndKindValidation() throws Exception {
        String token = login("demo@smartmail.local");

        http.perform(get("/api/v1/bots").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value("builtin-assistant"))
                .andExpect(jsonPath("$.data[0].name").isNotEmpty());
        http.perform(get("/api/v1/bots"))
                .andExpect(status().isUnauthorized());

        long sessionId = createSession(token, Map.of("title", "  自定义标题  "));
        http.perform(get("/api/v1/bots/builtin-assistant/sessions").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) sessionId))
                .andExpect(jsonPath("$.data[0].title").value("自定义标题"))
                .andExpect(jsonPath("$.data[0].kind").value("chat"))
                .andExpect(jsonPath("$.data[0].preview").value(nullValue()))
                .andExpect(jsonPath("$.data[0].lastMessageAt").isNotEmpty());

        // 没有任何用户消息的会话使用「新对话」作为占位标题。
        long emptySessionId = createSession(token, Map.of());
        http.perform(get("/api/v1/bots/builtin-assistant/sessions").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value((int) emptySessionId))
                .andExpect(jsonPath("$.data[0].title").value("新对话"));

        http.perform(get("/api/v1/bots/not-a-bot/sessions").header("Authorization", token))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/bots/builtin-assistant/sessions")
                        .param("kind", "run")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        http.perform(get("/api/v1/bots/builtin-assistant/sessions")
                        .param("kind", "bogus")
                        .header("Authorization", token))
                .andExpect(status().isBadRequest());
        http.perform(post("/api/v1/bots/builtin-assistant/sessions")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"run\"}"))
                .andExpect(status().isBadRequest());
        http.perform(get("/api/v1/sessions/not-a-number").header("Authorization", token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void chatPersistsMessagesAndDerivesTitleFromFirstUserMessage() throws Exception {
        String token = login("demo@smartmail.local");
        long sessionId = createSession(token, Map.of());
        String firstMessage = "帮我找一下最近关于项目答辩的邮件，并总结要点。这是超过四十个字符的额外内容，用来验证标题截断。";

        JsonNode first = chat(token, Map.of(
                "sessionId", "global_test_1",
                "scope", "GLOBAL",
                "message", firstMessage,
                "botSessionId", sessionId
        ));
        assertThat(first.path("sessionId").asText()).isEqualTo("global_test_1");
        assertThat(first.path("botSessionId").asLong()).isEqualTo(sessionId);
        assertThat(first.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(first.path("answer").asText()).isEqualTo(ASSISTANT_ANSWER);

        JsonNode second = chat(token, Map.of(
                "sessionId", "global_test_1",
                "scope", "GLOBAL",
                "message", "再总结一下优先级",
                "botSessionId", sessionId
        ));
        assertThat(second.path("botSessionId").asLong()).isEqualTo(sessionId);

        http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value((int) sessionId))
                .andExpect(jsonPath("$.data.botId").value("builtin-assistant"))
                .andExpect(jsonPath("$.data.kind").value("chat"))
                .andExpect(jsonPath("$.data.title").value(firstMessage.substring(0, 40)))
                .andExpect(jsonPath("$.data.messages.length()").value(4))
                .andExpect(jsonPath("$.data.messages[0].role").value("user"))
                .andExpect(jsonPath("$.data.messages[0].content").value(firstMessage))
                .andExpect(jsonPath("$.data.messages[0].toolCalls").value(nullValue()))
                .andExpect(jsonPath("$.data.messages[1].role").value("assistant"))
                .andExpect(jsonPath("$.data.messages[1].content").value(ASSISTANT_ANSWER))
                .andExpect(jsonPath("$.data.messages[1].toolCalls[0].tool").value("rag_tool"))
                .andExpect(jsonPath("$.data.messages[2].role").value("user"))
                .andExpect(jsonPath("$.data.messages[2].content").value("再总结一下优先级"))
                .andExpect(jsonPath("$.data.messages[3].role").value("assistant"));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_message WHERE session_id = ?", Integer.class, sessionId)).isEqualTo(4);
        assertThat(jdbc.queryForObject(
                "SELECT tool_calls FROM bot_message WHERE session_id = ? AND role = 'assistant' ORDER BY id LIMIT 1",
                String.class, sessionId)).contains("rag_tool");

        http.perform(get("/api/v1/bots/builtin-assistant/sessions").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].preview").value(ASSISTANT_ANSWER))
                .andExpect(jsonPath("$.data[0].lastMessageRole").value("assistant"));
    }

    @Test
    void sessionsAreListedByLastMessageTimeDescending() throws Exception {
        String token = login("demo@smartmail.local");
        // 较早创建的会话先不活跃，较晚创建的会话随后创建；之后让早会话重新活跃。
        long firstSession = createSession(token, Map.of("title", "较早创建"));
        Thread.sleep(20);
        long secondSession = createSession(token, Map.of("title", "较晚创建"));
        Thread.sleep(20);
        chat(token, Map.of("scope", "GLOBAL", "message", "第一条会话稍后活跃", "botSessionId", firstSession));

        assertThat(lastMessageAt(firstSession)).isAfter(lastMessageAt(secondSession));
        http.perform(get("/api/v1/bots/builtin-assistant/sessions").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value((int) firstSession))
                .andExpect(jsonPath("$.data[1].id").value((int) secondSession));
        http.perform(get("/api/v1/bots/builtin-assistant/sessions")
                        .param("kind", "chat")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    @Test
    void concurrentChatsOnSameSessionStayPairedAndOrdered() throws Exception {
        String token = login("demo@smartmail.local");
        long sessionId = createSession(token, Map.of());

        CountDownLatch bothAgentCalls = new CountDownLatch(2);
        when(aiService.chat(any())).thenAnswer(invocation -> {
            Map<String, Object> request = invocation.getArgument(0);
            String message = String.valueOf(request.get("message"));
            bothAgentCalls.countDown();
            if (!bothAgentCalls.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发测试等待 Agent 调用超时");
            }
            return Map.of(
                    "status", "SUCCEEDED",
                    "answer", "回答:" + message,
                    "mode", "rules-fallback",
                    "provider", "RULES",
                    "model", "deterministic-rules-v2",
                    "toolCalls", List.of(),
                    "pendingActions", List.of()
            );
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<JsonNode> first = pool.submit(() -> chat(token, Map.of(
                    "scope", "GLOBAL", "message", "并发问题一", "botSessionId", sessionId)));
            Future<JsonNode> second = pool.submit(() -> chat(token, Map.of(
                    "scope", "GLOBAL", "message", "并发问题二", "botSessionId", sessionId)));
            assertThat(first.get(20, TimeUnit.SECONDS).path("botSessionId").asLong()).isEqualTo(sessionId);
            assertThat(second.get(20, TimeUnit.SECONDS).path("botSessionId").asLong()).isEqualTo(sessionId);
        } finally {
            pool.shutdownNow();
        }

        JsonNode detail = detail(token, sessionId);
        JsonNode messages = detail.path("messages");
        assertThat(messages.size()).isEqualTo(4);
        // 每轮必须严格是 user + assistant 成对出现，两轮按事务串行顺序落库。
        assertThat(messages.get(0).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("assistant");
        assertThat(messages.get(2).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(3).path("role").asText()).isEqualTo("assistant");
        // 逐对核对问题与回答，避免只检查角色序列而掩盖错配。
        assertThat(messages.get(1).path("content").asText())
                .isEqualTo("回答:" + messages.get(0).path("content").asText());
        assertThat(messages.get(3).path("content").asText())
                .isEqualTo("回答:" + messages.get(2).path("content").asText());
        assertThat(messages.get(0).path("content").asText() + "|" + messages.get(2).path("content").asText())
                .isIn("并发问题一|并发问题二", "并发问题二|并发问题一");
        // 标题由锁内看到的首条用户消息决定，第二轮不会覆盖。
        assertThat(detail.path("title").asText()).isEqualTo(messages.get(0).path("content").asText());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_message WHERE session_id = ?", Integer.class, sessionId)).isEqualTo(4);
    }

    @Test
    void legacyChatWithoutSessionIdStillWorksAndCreatesBotSession() throws Exception {
        String token = login("demo@smartmail.local");

        // 旧调用方：只传字符串 sessionId，不传 botSessionId。
        JsonNode legacy = chat(token, Map.of(
                "sessionId", "global_legacy_1",
                "scope", "GLOBAL",
                "message", "旧调用方的全局提问"
        ));
        assertThat(legacy.path("sessionId").asText()).isEqualTo("global_legacy_1");
        assertThat(legacy.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(legacy.path("answer").asText()).isEqualTo(ASSISTANT_ANSWER);
        long legacyBotSessionId = legacy.path("botSessionId").asLong();
        assertThat(legacyBotSessionId).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bot_session", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bot_message", Integer.class)).isEqualTo(2);

        // 响应返回的 botSessionId 可直接用于详情和续聊。
        JsonNode continued = chat(token, Map.of(
                "scope", "GLOBAL",
                "message", "沿用响应里的 botSessionId 继续聊",
                "botSessionId", legacyBotSessionId
        ));
        assertThat(continued.path("botSessionId").asLong()).isEqualTo(legacyBotSessionId);
        assertThat(detail(token, legacyBotSessionId).path("messages").size()).isEqualTo(4);

        // 旧调用方：连 sessionId 都不传，沿用服务端生成 as_ 前缀会话字符串。
        JsonNode generated = chat(token, Map.of("scope", "GLOBAL", "message", "完全没有会话标识的提问"));
        assertThat(generated.path("sessionId").asText()).startsWith("as_");
        long generatedBotSessionId = generated.path("botSessionId").asLong();
        assertThat(generatedBotSessionId).isPositive();
        assertThat(generatedBotSessionId).isNotEqualTo(legacyBotSessionId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bot_session", Integer.class)).isEqualTo(2);

        // 数字 sessionId 仍只是旧的动作会话字符串，不会隐式落进 Bot 会话。
        JsonNode numericLegacySessionId = chat(token, Map.of(
                "sessionId", generatedBotSessionId,
                "scope", "GLOBAL",
                "message", "数字 sessionId 只作旧语义使用"
        ));
        assertThat(numericLegacySessionId.path("sessionId").asText())
                .isEqualTo(String.valueOf(generatedBotSessionId));
        assertThat(numericLegacySessionId.path("botSessionId").asLong()).isNotEqualTo(generatedBotSessionId);
        assertThat(detail(token, generatedBotSessionId).path("messages").size()).isEqualTo(2);
    }

    @Test
    void crossUserAccessReturnsNotFound() throws Exception {
        String ownerToken = login("demo@smartmail.local");
        String otherToken = login("teacher@smartmail.local");
        long sessionId = createSession(ownerToken, Map.of());
        chat(ownerToken, Map.of("scope", "GLOBAL", "message", "只属于 demo 的对话", "botSessionId", sessionId));

        http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", otherToken))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/bots/builtin-assistant/sessions").header("Authorization", otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        clearInvocations(aiService);
        postChat(otherToken, Map.of("scope", "GLOBAL", "message", "越权写入", "botSessionId", sessionId))
                .andExpect(status().isNotFound());
        postChat(otherToken, Map.of("scope", "GLOBAL", "message", "不存在的会话", "botSessionId", 99999999L))
                .andExpect(status().isNotFound());
        // 归属校验发生在调用 Agent 之前。
        verify(aiService, never()).chat(any());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_message WHERE session_id = ?", Integer.class, sessionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_message WHERE content = '越权写入'", Integer.class)).isZero();
    }

    private LocalDateTime lastMessageAt(long sessionId) {
        return jdbc.queryForObject(
                "SELECT last_message_at FROM bot_session WHERE id = ?", LocalDateTime.class, sessionId);
    }

    private JsonNode detail(String token, long sessionId) throws Exception {
        MvcResult result = http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", token))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private String login(String email) throws Exception {
        MvcResult result = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();
    }

    private long createSession(String token, Map<String, Object> body) throws Exception {
        MvcResult result = http.perform(post("/api/v1/bots/builtin-assistant/sessions")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("id").asLong();
    }

    private JsonNode chat(String token, Map<String, Object> body) throws Exception {
        MvcResult result = postChat(token, body)
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private org.springframework.test.web.servlet.ResultActions postChat(String token, Map<String, Object> body)
            throws Exception {
        return http.perform(post("/api/v1/agent/chat")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body)));
    }
}
