package com.smartmail.bot.service;

import com.smartmail.bot.entity.BotMessage;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
        FailingBotSessionService.failAfterUserMetadata = false;
        FailingBotSessionService.failAfterAssistantMetadata = false;
        FailingBotSessionService.capturedUserMetadata = null;
        FailingBotSessionService.capturedAssistantMetadata = null;
    }

    @Test
    void userMessageAndMetadataAreWrittenBeforeInTransactionActions() {
        AtomicInteger visibleUserMessages = new AtomicInteger();
        AtomicReference<String> visibleTitle = new AtomicReference<>();

        BotRoundPersistResult result = sessions.persistRound(
                1L, null, "动作执行前应已落库的问题",
                () -> {
                    // callback 使用同事务连接，读到的是本事务尚未提交的写入。
                    visibleUserMessages.set(jdbc.queryForObject(
                            "SELECT COUNT(*) FROM bot_message WHERE role = 'user'", Integer.class));
                    visibleTitle.set(jdbc.queryForObject(
                            "SELECT title FROM bot_session WHERE user_id = 1 ORDER BY id DESC LIMIT 1",
                            String.class));
                },
                "动作执行后的回答", List.of());

        assertThat(result.assistantPersisted()).isTrue();
        assertThat(visibleUserMessages.get()).isEqualTo(1);
        assertThat(visibleTitle.get()).isEqualTo("动作执行前应已落库的问题");
        assertThat(messageCount(result.session().getId(), "user")).isEqualTo(1);
        assertThat(messageCount(result.session().getId(), "assistant")).isEqualTo(1);
    }

    @Test
    void inTransactionActionFailureRollsBackWholeRound() {
        Long itemId = jdbc.queryForObject(
                "SELECT id FROM mailbox_item WHERE user_id = 1 ORDER BY id LIMIT 1", Long.class);
        String priorityBefore = jdbc.queryForObject(
                "SELECT priority FROM mailbox_item WHERE id = ?", String.class, itemId);

        assertThatThrownBy(() -> sessions.persistRound(
                1L, null, "会随动作一起回滚的问题",
                () -> {
                    jdbc.update("UPDATE mailbox_item SET priority = 'URGENT' WHERE id = ?", itemId);
                    throw new IllegalStateException("injected action failure");
                },
                "不应落库的回答", List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected action failure");

        assertThat(count("bot_session")).isZero();
        assertThat(count("bot_message")).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT priority FROM mailbox_item WHERE id = ?", String.class, itemId))
                .isEqualTo(priorityBefore);
    }

    @Test
    void assistantInsertFailureKeepsUserTurnAndRollsBackAssistantMetadata() {
        FailingBotSessionService.failAssistantInsert = true;

        BotRoundPersistResult result = sessions.persistRound(
                1L, null, "失败前的问题", null, "不应落库的回答", List.of());

        assertThat(result.assistantPersisted()).isFalse();
        assertThat(messageCount(result.session().getId(), "user")).isEqualTo(1);
        assertThat(messageCount(result.session().getId(), "assistant")).isZero();
        assertMetadata(result.session().getId(), FailingBotSessionService.capturedUserMetadata);
    }

    @Test
    void assistantMetadataUpdateFailureRollsBackAssistantButKeepsUserTurn() {
        FailingBotSessionService.failAfterAssistantMetadata = true;

        BotRoundPersistResult result = sessions.persistRound(
                1L, null, "元数据回滚问题", null, "回答写入后元数据更新抛错", List.of());

        // 元数据更新确实执行过，随后抛错触发 savepoint 回滚。
        assertThat(FailingBotSessionService.capturedAssistantMetadata).isNotNull();
        assertThat(result.assistantPersisted()).isFalse();
        assertThat(messageCount(result.session().getId(), "user")).isEqualTo(1);
        assertThat(messageCount(result.session().getId(), "assistant")).isZero();
        // 从事务外核对：标题、last_message_at、updated_at 仍等于用户轮次提交后的值。
        assertMetadata(result.session().getId(), FailingBotSessionService.capturedUserMetadata);
    }

    @Test
    void userMetadataUpdateFailureRollsBackWholeRound() {
        FailingBotSessionService.failAfterUserMetadata = true;

        assertThatThrownBy(() -> sessions.persistRound(
                1L, null, "不应留下的新会话", null, "不应落库的回答", List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("injected user metadata failure");

        assertThat(count("bot_session")).isZero();
        assertThat(count("bot_message")).isZero();
    }

    private void assertMetadata(long sessionId, SessionMetadata expected) {
        assertThat(expected).isNotNull();
        SessionMetadata actual = new SessionMetadata(
                jdbc.queryForObject("SELECT title FROM bot_session WHERE id = ?", String.class, sessionId),
                jdbc.queryForObject("SELECT last_message_at FROM bot_session WHERE id = ?",
                        LocalDateTime.class, sessionId),
                jdbc.queryForObject("SELECT updated_at FROM bot_session WHERE id = ?",
                        LocalDateTime.class, sessionId));
        assertThat(actual.title()).isEqualTo(expected.title());
        assertThat(actual.lastMessageAt()).isEqualTo(expected.lastMessageAt());
        assertThat(actual.updatedAt()).isEqualTo(expected.updatedAt());
    }

    private int messageCount(long sessionId, String role) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_message WHERE session_id = ? AND role = ?",
                Integer.class, sessionId, role);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private record SessionMetadata(String title, LocalDateTime lastMessageAt, LocalDateTime updatedAt) {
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
     * 在事务内的指定位置注入失败，验证从外部观察到的回滚结果。
     */
    static class FailingBotSessionService extends BotSessionService {
        // Spring 事务代理与目标对象是不同实例，用静态开关让代理调用真正命中目标。
        static volatile boolean failAssistantInsert;
        static volatile boolean failAfterUserMetadata;
        static volatile boolean failAfterAssistantMetadata;
        static volatile SessionMetadata capturedUserMetadata;
        static volatile SessionMetadata capturedAssistantMetadata;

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

        @Override
        void afterUserMetadataUpdate(BotSession session) {
            capturedUserMetadata = new SessionMetadata(
                    session.getTitle(), session.getLastMessageAt(), session.getUpdatedAt());
            if (failAfterUserMetadata) {
                throw new IllegalStateException("injected user metadata failure");
            }
        }

        @Override
        void afterAssistantMetadataUpdate(BotSession session) {
            capturedAssistantMetadata = new SessionMetadata(
                    session.getTitle(), session.getLastMessageAt(), session.getUpdatedAt());
            if (failAfterAssistantMetadata) {
                throw new IllegalStateException("injected assistant metadata failure");
            }
        }
    }
}
