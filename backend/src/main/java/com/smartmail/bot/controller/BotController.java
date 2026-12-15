package com.smartmail.bot.controller;

import com.smartmail.bot.dto.BotSessionDetail;
import com.smartmail.bot.dto.BotSessionSummary;
import com.smartmail.bot.dto.BotSummary;
import com.smartmail.bot.dto.CreateBotSessionRequest;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.service.BotCatalog;
import com.smartmail.bot.service.BotSessionService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/bots")
public class BotController {

    private final BotCatalog botCatalog;
    private final BotSessionService sessionService;

    public BotController(BotCatalog botCatalog, BotSessionService sessionService) {
        this.botCatalog = botCatalog;
        this.sessionService = sessionService;
    }

    @GetMapping
    public ApiResponse<List<BotSummary>> list() {
        UserContext.requireUserId();
        return ApiResponse.ok(botCatalog.list());
    }

    @GetMapping("/{botId}/sessions")
    public ApiResponse<List<BotSessionSummary>> sessions(
            @PathVariable String botId,
            @RequestParam(defaultValue = "all") String kind
    ) {
        Long userId = UserContext.requireUserId();
        botCatalog.require(botId);
        return ApiResponse.ok(sessionService.listSessions(userId, botId, kind));
    }

    @PostMapping("/{botId}/sessions")
    public ApiResponse<BotSessionDetail> create(
            @PathVariable String botId,
            @RequestBody(required = false) CreateBotSessionRequest request
    ) {
        Long userId = UserContext.requireUserId();
        botCatalog.require(botId);
        requireChatKind(request == null ? null : request.kind());
        BotSession session = sessionService.createChatSession(
                userId,
                botId,
                request == null ? null : request.title()
        );
        return ApiResponse.ok(sessionService.detail(userId, session.getId()));
    }

    private void requireChatKind(String kind) {
        if (kind == null || kind.isBlank() || BotSessionService.KIND_CHAT.equalsIgnoreCase(kind.trim())) {
            return;
        }
        if (BotSessionService.KIND_RUN.equalsIgnoreCase(kind.trim())) {
            throw new BusinessException(400, "自动运行会话本轮暂不支持");
        }
        throw new BusinessException(400, "不支持的会话类型: " + kind);
    }
}
