package com.smartmail.bot.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.bot.dto.BotMessageView;
import com.smartmail.bot.dto.BotSessionDetail;
import com.smartmail.bot.dto.BotSessionSummary;
import com.smartmail.bot.entity.BotMessage;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.mapper.BotMessageMapper;
import com.smartmail.bot.mapper.BotSessionMapper;
import com.smartmail.bot.mapper.BotSessionSummaryRow;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.util.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Bot 会话与消息的读写。所有查询都以 userId 收敛，跨用户访问一律按 404 处理。
 */
@Service
public class BotSessionService {

    private static final Logger log = LoggerFactory.getLogger(BotSessionService.class);

    public static final String KIND_CHAT = "chat";
    public static final String KIND_RUN = "run";

    static final String DEFAULT_TITLE = "新对话";
    static final int TITLE_MAX_CHARS = 40;
    static final int PREVIEW_MAX_CHARS = 80;
    private static final int TITLE_COLUMN_MAX_CHARS = 200;

    private final BotSessionMapper sessionMapper;
    private final BotMessageMapper messageMapper;

    public BotSessionService(BotSessionMapper sessionMapper, BotMessageMapper messageMapper) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
    }

    public BotSession createChatSession(Long userId, String botId, String title) {
        return insertSession(userId, botId, title, KIND_CHAT, nowMicros());
    }

    /**
     * 触发引擎唤醒内置 Bot 时使用：先建一个 kind=run 的会话，再把自动运行的一轮
     * 对话追加进去。run 会话在 Bots 空间可按 kind 过滤查看，与人工 chat 分开。
     */
    public BotSession createRunSession(Long userId, String botId, String title) {
        return insertSession(userId, botId, title, KIND_RUN, nowMicros());
    }

    public BotSession requireOwned(Long userId, Long sessionId) {
        BotSession session = findOwned(userId, sessionId);
        if (session == null) {
            throw new BusinessException(404, "会话不存在或无权访问");
        }
        return session;
    }

    public BotSession findOwned(Long userId, Long sessionId) {
        if (sessionId == null) {
            return null;
        }
        BotSession session = sessionMapper.selectById(sessionId);
        if (session == null || !userId.equals(session.getUserId())) {
            return null;
        }
        return session;
    }

    /**
     * 一轮对话的落库事务：先写 user 消息并更新元数据，再在同一事务内执行纯库内动作，
     * 最后用 savepoint 隔离 assistant 消息。assistant 写入失败时回滚到 savepoint，
     * 保留 user 轮次与已执行动作，由调用方标记可重试。
     * 会话行锁覆盖整轮，保证并发轮次的 user/assistant 成对、按提交顺序落库。
     */
    @Transactional
    public BotRoundPersistResult persistRound(
            Long userId,
            Long sessionId,
            String userContent,
            Runnable inTransactionActions,
            String assistantContent,
            List<Map<String, Object>> toolCalls
    ) {
        BotSession session;
        boolean firstUserMessage;
        LocalDateTime userNow;
        if (sessionId == null) {
            userNow = nowMicros();
            session = insertSession(userId, BotCatalog.BUILTIN_BOT_ID, null, KIND_CHAT, userNow);
            firstUserMessage = true;
        } else {
            session = lockOwned(userId, sessionId);
            // 锁内取时间，保证并发轮次的 created_at 与提交顺序一致；同微秒再由 id 排序。
            userNow = nowMicros();
            firstUserMessage = !hasUserMessage(session.getId());
        }

        insertMessage(session, "user", userContent, null, userNow);
        if (firstUserMessage) {
            session.setTitle(titleFrom(userContent));
        }
        session.setLastMessageAt(userNow);
        session.setUpdatedAt(userNow);
        sessionMapper.updateById(session);
        afterUserMetadataUpdate(session);

        // 自动邮件动作是纯库内更新，和 user 轮次同事务；失败时整轮回滚，不会出现动作已生效但无聊天记录。
        if (inTransactionActions != null) {
            inTransactionActions.run();
        }

        Object assistantSavepoint = TransactionAspectSupport.currentTransactionStatus().createSavepoint();
        boolean assistantPersisted;
        try {
            LocalDateTime assistantNow = nowMicros();
            insertMessage(session, "assistant", assistantContent, toolCalls, assistantNow);
            session.setLastMessageAt(assistantNow);
            session.setUpdatedAt(assistantNow);
            sessionMapper.updateById(session);
            afterAssistantMetadataUpdate(session);
            assistantPersisted = true;
        } catch (RuntimeException ex) {
            // 只回滚助手消息和助手阶段元数据，保留已提交的 user 轮次与动作。
            TransactionAspectSupport.currentTransactionStatus().rollbackToSavepoint(assistantSavepoint);
            session.setLastMessageAt(userNow);
            session.setUpdatedAt(userNow);
            log.error("Bot 助手消息落库失败，保留用户轮次并标记可重试, sessionId={}", session.getId(), ex);
            assistantPersisted = false;
        }
        return new BotRoundPersistResult(session, assistantPersisted);
    }

    /**
     * 同包测试扩展点：在 user 元数据更新后注入失败，验证整轮回滚。
     */
    void afterUserMetadataUpdate(BotSession session) {
    }

    /**
     * 同包测试扩展点：在 assistant 元数据更新后注入失败，验证 savepoint 回滚。
     */
    void afterAssistantMetadataUpdate(BotSession session) {
    }

    /**
     * 列表按 last_message_at 倒序；kind=all 返回全部，chat/run 只返回对应类型。
     * 最后一条消息由数据库按会话计算，只投影摘要字段，不加载历史消息。
     */
    public List<BotSessionSummary> listSessions(Long userId, String botId, String kind) {
        String filter = normalizeKindFilter(kind);
        List<BotSessionSummaryRow> rows = sessionMapper.listSummaries(userId, botId, filter);
        List<BotSessionSummary> summaries = new ArrayList<>(rows.size());
        for (BotSessionSummaryRow row : rows) {
            boolean hasLastMessage = row.getLastMessageRole() != null;
            summaries.add(new BotSessionSummary(
                    row.getId(),
                    row.getBotId(),
                    row.getTitle(),
                    row.getKind(),
                    hasLastMessage ? preview(row.getLastMessageContent()) : null,
                    hasLastMessage ? row.getLastMessageRole() : null,
                    row.getLastMessageAt(),
                    row.getCreatedAt(),
                    row.getUpdatedAt()
            ));
        }
        return summaries;
    }

    public BotSessionDetail detail(Long userId, Long sessionId) {
        BotSession session = requireOwned(userId, sessionId);
        List<BotMessage> messages = messageMapper.selectList(new QueryWrapper<BotMessage>()
                .eq("session_id", session.getId())
                .orderByAsc("created_at")
                .orderByAsc("id"));
        List<BotMessageView> views = new ArrayList<>(messages.size());
        for (BotMessage message : messages) {
            views.add(toView(message));
        }
        return new BotSessionDetail(
                session.getId(),
                session.getBotId(),
                session.getTitle(),
                session.getKind(),
                session.getCreatedAt(),
                session.getUpdatedAt(),
                session.getLastMessageAt(),
                views
        );
    }

    private BotSession insertSession(Long userId, String botId, String title, String kind, LocalDateTime now) {
        BotSession session = new BotSession();
        session.setUserId(userId);
        session.setBotId(botId);
        session.setTitle(title == null || title.isBlank()
                ? DEFAULT_TITLE
                : truncate(title.trim(), TITLE_COLUMN_MAX_CHARS));
        session.setKind(kind);
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        // 新会话还没有消息，但以创建时间作为活动时间，保证列表排序稳定且可用索引。
        session.setLastMessageAt(now);
        sessionMapper.insert(session);
        return session;
    }

    private BotSession lockOwned(Long userId, Long sessionId) {
        BotSession session = sessionMapper.selectByIdForUpdate(sessionId);
        if (session == null || !userId.equals(session.getUserId())) {
            throw new BusinessException(404, "会话不存在或无权访问");
        }
        return session;
    }

    /**
     * 包内可见，便于同包测试注入写入失败以验证事务回滚。
     */
    void insertMessage(
            BotSession session,
            String role,
            String content,
            List<Map<String, Object>> toolCalls,
            LocalDateTime createdAt
    ) {
        BotMessage message = new BotMessage();
        message.setSessionId(session.getId());
        message.setRole(role);
        message.setContent(content);
        message.setToolCalls(toolCalls == null || toolCalls.isEmpty() ? null : JsonUtil.toJson(toolCalls));
        message.setCreatedAt(createdAt);
        messageMapper.insert(message);
    }

    private boolean hasUserMessage(Long sessionId) {
        Long count = messageMapper.selectCount(new QueryWrapper<BotMessage>()
                .eq("session_id", sessionId)
                .eq("role", "user"));
        return count != null && count > 0;
    }

    private BotMessageView toView(BotMessage message) {
        String raw = message.getToolCalls();
        return new BotMessageView(
                message.getId(),
                message.getRole(),
                message.getContent(),
                raw == null || raw.isBlank() ? null : JsonUtil.parseTree(raw),
                message.getCreatedAt()
        );
    }

    private String normalizeKindFilter(String kind) {
        if (kind == null || kind.isBlank() || "all".equalsIgnoreCase(kind.trim())) {
            return null;
        }
        String normalized = kind.trim().toLowerCase(Locale.ROOT);
        if (!KIND_CHAT.equals(normalized) && !KIND_RUN.equals(normalized)) {
            throw new BusinessException(400, "不支持的会话类型: " + kind);
        }
        return normalized;
    }

    static String titleFrom(String content) {
        String normalized = normalizeWhitespace(content);
        return normalized.isEmpty() ? DEFAULT_TITLE : truncate(normalized, TITLE_MAX_CHARS);
    }

    static String preview(String content) {
        return truncate(normalizeWhitespace(content), PREVIEW_MAX_CHARS);
    }

    private static String normalizeWhitespace(String content) {
        if (content == null) {
            return "";
        }
        return content.strip().replaceAll("\\s+", " ");
    }

    private static String truncate(String value, int maxCodePoints) {
        int codePointCount = value.codePointCount(0, value.length());
        if (codePointCount <= maxCodePoints) {
            return value;
        }
        int end = value.offsetByCodePoints(0, maxCodePoints);
        return value.substring(0, end);
    }

    private static LocalDateTime nowMicros() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }
}
