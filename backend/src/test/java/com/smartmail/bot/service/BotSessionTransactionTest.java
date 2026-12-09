package com.smartmail.bot.service;

import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.mapper.BotMessageMapper;
import com.smartmail.bot.mapper.BotSessionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bot-sessions-transaction;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-bot-sessions-transaction"
})
class BotSessionTransactionTest {

    @Autowired
    FailingBotSessionService sessions;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM bot_message");
        jdbc.update("DELETE FROM bot_session");
        FailingBotSessionService.failAssistantInsert = false;
    }

    @Test
    void assistantInsertFailureRollsBackNewSessionAndUserMessage() {
        FailingBotSessionService.failAssistantInsert = true;

        assertThatThrownBy(() -> sessions.persistExchange(
                1L, null, "第一轮问题", "第一轮回答", List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected assistant insert failure");

        // 新建会话的 user 消息已经执行过 insert，但整轮事务回滚后不留空会话或单条消息。
        assertThat(count("bot_session")).isZero();
        assertThat(count("bot_message")).isZero();
    }

    @Test
    void assistantInsertFailureLeavesExistingSessionUntouched() {
        BotSession existing = sessions.createChatSession(1L, BotCatalog.BUILTIN_BOT_ID, "已有会话");
        LocalDateTime lastMessageAtBefore = existing.getLastMessageAt();

        FailingBotSessionService.failAssistantInsert = true;

        assertThatThrownBy(() -> sessions.persistExchange(
                1L, existing.getId(), "不应落库的问题", "不应落库的回答", List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected assistant insert failure");

        assertThat(count("bot_message")).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT title FROM bot_session WHERE id = ?", String.class, existing.getId()))
                .isEqualTo("已有会话");
        assertThat(jdbc.queryForObject(
                "SELECT last_message_at FROM bot_session WHERE id = ?", LocalDateTime.class, existing.getId()))
                .isEqualTo(lastMessageAtBefore);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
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

    /**
     * 在助手消息写入处注入失败，验证 persistExchange 的事务整体回滚。
     */
    static class FailingBotSessionService extends BotSessionService {
        // Spring 事务代理与目标对象是不同实例，用静态开关让代理调用真正命中目标。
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
