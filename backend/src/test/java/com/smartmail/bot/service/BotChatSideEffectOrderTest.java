package com.smartmail.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.ai.service.AiService;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.mapper.BotMessageMapper;
import com.smartmail.bot.mapper.BotSessionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证自动执行邮件动作与新会话落库的顺序：用户轮次和动作先提交，助手消息失败时用户轮次保留并可重试。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bot-side-effect-order;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-bot-side-effect-order"
})
@AutoConfigureMockMvc
class BotChatSideEffectOrderTest {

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
        FailingBotSessionService.failAssistantInsert = false;
        jdbc.update("UPDATE user_setting SET agent_auto_write_enabled = TRUE WHERE user_id = ?", userId());
        when(aiService.isGloballyEnabled()).thenReturn(true);
        when(aiService.chat(any())).thenReturn(Map.of(
                "status", "SUCCEEDED",
                "answer", "已准备把邮件设为高优先级。",
                "mode", "rules-fallback",
                "provider", "RULES",
                "model", "deterministic-rules-v2",
                "toolCalls", List.of(),
                "pendingActions", List.of(Map.of(
                        "actionId", "s1:item:SET_PRIORITY",
                        "type", "SET_PRIORITY",
                        "label", "设置优先级: HIGH",
                        "payload", Map.of("mailItemId", firstMailItemId(), "priority", "HIGH"),
                        "status", "PENDING"
                ))
        ));
    }

    @Test
    void autoActionAndUserTurnAreCommittedBeforeAssistantPersistenceFailure() throws Exception {
        long itemId = firstMailItemId();
        FailingBotSessionService.failAssistantInsert = true;

        JsonNode response = chat(login("demo@smartmail.local"), "把最近的邮件设为高优先级");

        assertThat(response.path("status").asText()).isEqualTo("PARTIAL");
        assertThat(response.path("retryable").asBoolean()).isTrue();
        long sessionId = response.path("botSessionId").asLong();
        assertThat(sessionId).isPositive();
        assertThat(response.path("pendingActions").get(0).path("status").asText()).isEqualTo("EXECUTED");

        // 动作已生效，同时用户轮次已落库：不会出现"邮件动作生效但聊天无记录"。
        assertThat(jdbc.queryForObject("SELECT priority FROM mailbox_item WHERE id = ?", String.class, itemId))
                .isEqualTo("HIGH");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_message WHERE session_id = ?", Integer.class, sessionId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT role FROM bot_message WHERE session_id = ?", String.class, sessionId)).isEqualTo("user");
        assertThat(jdbc.queryForObject(
                "SELECT content FROM bot_message WHERE session_id = ?", String.class, sessionId))
                .isEqualTo("把最近的邮件设为高优先级");

        // 详情中最后一条消息仍是 user，前端可据此提示补全助手回复。
        http.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", login("demo@smartmail.local")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.messages.length()").value(1))
                .andExpect(jsonPath("$.data.messages[0].role").value("user"));
    }

    private JsonNode chat(String token, String message) throws Exception {
        MvcResult result = http.perform(post("/api/v1/agent/chat")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "scope", "GLOBAL",
                                "message", message))))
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

    private long userId() {
        return jdbc.queryForObject(
                "SELECT id FROM sys_user WHERE email = 'demo@smartmail.local'", Long.class);
    }

    private long firstMailItemId() {
        return jdbc.queryForObject(
                "SELECT id FROM mailbox_item WHERE user_id = ? ORDER BY id LIMIT 1", Long.class, userId());
    }

    @TestConfiguration
    static class FailingServiceConfig {
        @Bean
        @Primary
        FailingBotSessionService failingBotSessionService(
                BotSessionMapper sessionMapper,
                BotMessageMapper messageMapper
        ) {
            return new FailingBotSessionService(sessionMapper, messageMapper);
        }
    }

    static class FailingBotSessionService extends BotSessionService {
        static volatile boolean failAssistantInsert;

        FailingBotSessionService(BotSessionMapper sessionMapper, BotMessageMapper messageMapper) {
            super(sessionMapper, messageMapper);
        }

        @Override
        void insertMessage(
                BotSession session,
                String role,
                String content,
                List<Map<String, Object>> toolCalls,
                LocalDateTime createdAt
        ) {
            if (failAssistantInsert && "assistant".equals(role)) {
                throw new IllegalStateException("injected assistant insert failure");
            }
            super.insertMessage(session, role, content, toolCalls, createdAt);
        }
    }
}
