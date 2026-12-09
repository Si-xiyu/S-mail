package com.smartmail.bot.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.bot.dto.BotMessageView;
import com.smartmail.bot.dto.BotSessionDetail;
import com.smartmail.bot.dto.BotSessionSummary;
import com.smartmail.bot.entity.BotMessage;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.mapper.BotMessageMapper;
import com.smartmail.bot.mapper.BotSessionMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.util.JsonUtil;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Bot 会话与消息的读写。所有查询都以 userId 收敛，跨用户访问一律按 404 处理。
 */
@Service
public class BotSessionService {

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

    /**
     * 打开聊天会话：未指定会话时新建 chat 会话，否则校验归属后复用。
     */
    public BotSession openChatSession(Long userId, Long sessionId) {
        if (sessionId == null) {
            return createChatSession(userId, BotCatalog.BUILTIN_BOT_ID, null);
        }
        return requireOwned(userId, sessionId);
    }

    public BotSession createChatSession(Long userId, String botId, String title) {
        LocalDateTime now = LocalDateTime.now();
        BotSession session = new BotSession();
        session.setUserId(userId);
        session.setBotId(botId);
        session.setTitle(title == null || title.isBlank()
                ? DEFAULT_TITLE
                : truncate(title.trim(), TITLE_COLUMN_MAX_CHARS));
        session.setKind(KIND_CHAT);
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        // 新会话还没有消息，但以创建时间作为活动时间，保证列表排序稳定且可用索引。
        session.setLastMessageAt(now);
        sessionMapper.insert(session);
        return session;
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
     * 追加一条消息。首条用户消息会把会话标题设为消息前 40 个字符。
     */
    public BotMessage appendMessage(BotSession session, String role, String content, List<Map<String, Object>> toolCalls) {
        LocalDateTime now = LocalDateTime.now();
        boolean firstUserMessage = "user".equals(role) && !hasUserMessage(session.getId());

        BotMessage message = new BotMessage();
        message.setSessionId(session.getId());
        message.setRole(role);
        message.setContent(content);
        message.setToolCalls(toolCalls == null || toolCalls.isEmpty() ? null : JsonUtil.toJson(toolCalls));
        message.setCreatedAt(now);
        messageMapper.insert(message);

        if (firstUserMessage) {
            session.setTitle(titleFrom(content));
        }
        session.setLastMessageAt(now);
        session.setUpdatedAt(now);
        sessionMapper.updateById(session);
        return message;
    }

    /**
     * 列表按 last_message_at 倒序；kind=all 返回全部，chat/run 只返回对应类型。
     */
    public List<BotSessionSummary> listSessions(Long userId, String botId, String kind) {
        String filter = normalizeKindFilter(kind);
        List<BotSession> sessions = filter == null
                ? sessionMapper.listByUserAndBot(userId, botId)
                : sessionMapper.listByUserAndBotAndKind(userId, botId, filter);
        if (sessions.isEmpty()) {
            return List.of();
        }

        Map<Long, BotMessage> latestBySession = latestMessages(sessions);
        List<BotSessionSummary> summaries = new ArrayList<>(sessions.size());
        for (BotSession session : sessions) {
            BotMessage latest = latestBySession.get(session.getId());
            summaries.add(new BotSessionSummary(
                    session.getId(),
                    session.getBotId(),
                    session.getTitle(),
                    session.getKind(),
                    latest == null ? null : preview(latest.getContent()),
                    latest == null ? null : latest.getRole(),
                    session.getLastMessageAt(),
                    session.getCreatedAt(),
                    session.getUpdatedAt()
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

    private boolean hasUserMessage(Long sessionId) {
        Long count = messageMapper.selectCount(new QueryWrapper<BotMessage>()
                .eq("session_id", sessionId)
                .eq("role", "user"));
        return count != null && count > 0;
    }

    private Map<Long, BotMessage> latestMessages(List<BotSession> sessions) {
        List<Long> ids = sessions.stream().map(BotSession::getId).toList();
        List<BotMessage> messages = messageMapper.selectList(new QueryWrapper<BotMessage>()
                .in("session_id", ids)
                .orderByAsc("created_at")
                .orderByAsc("id"));
        Map<Long, BotMessage> latest = new HashMap<>();
        for (BotMessage message : messages) {
            latest.put(message.getSessionId(), message);
        }
        return latest;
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
}
