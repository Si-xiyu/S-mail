package com.smartmail.bot.controller;

import com.smartmail.bot.dto.BotSessionDetail;
import com.smartmail.bot.service.BotSessionService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sessions")
public class BotSessionController {

    private final BotSessionService sessionService;

    public BotSessionController(BotSessionService sessionService) {
        this.sessionService = sessionService;
    }

    @GetMapping("/{sessionId}")
    public ApiResponse<BotSessionDetail> detail(@PathVariable String sessionId) {
        Long userId = UserContext.requireUserId();
        return ApiResponse.ok(sessionService.detail(userId, parseSessionId(sessionId)));
    }

    private Long parseSessionId(String raw) {
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException ex) {
            throw new BusinessException(400, "会话 ID 无效");
        }
    }
}
