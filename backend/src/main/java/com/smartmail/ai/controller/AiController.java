package com.smartmail.ai.controller;

import com.smartmail.ai.dto.AgentTaskResponse;
import com.smartmail.ai.service.AiService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/ai/mails")
public class AiController {
    private final AiService aiService;
    private final MailboxItemMapper mailboxItemMapper;
    private final UserSettingService userSettingService;
    private final boolean llmEnabled;

    public AiController(AiService aiService) {
        this(aiService, null, null, true);
    }

    @Autowired
    public AiController(
            AiService aiService,
            MailboxItemMapper mailboxItemMapper,
            UserSettingService userSettingService,
            @Value("${smartmail.ai.llm-enabled:true}") boolean llmEnabled
    ) {
        this.aiService = aiService;
        this.mailboxItemMapper = mailboxItemMapper;
        this.userSettingService = userSettingService;
        this.llmEnabled = llmEnabled;
    }

    @PostMapping("/{mailId}/summary")
    public ApiResponse<AgentTaskResponse> summary(@PathVariable Long mailId) {
        return ApiResponse.ok(runChecked(mailId, "summary"));
    }

    @PostMapping("/{mailId}/reply-draft")
    public ApiResponse<AgentTaskResponse> replyDraft(@PathVariable Long mailId) {
        return ApiResponse.ok(runChecked(mailId, "reply_draft"));
    }

    @PostMapping("/{mailId}/analyze")
    public ApiResponse<AgentTaskResponse> analyze(@PathVariable Long mailId) {
        return ApiResponse.ok(runChecked(mailId, "analyze"));
    }

    private AgentTaskResponse runChecked(Long mailId, String task) {
        Long userId = UserContext.requireUserId();
        if (mailboxItemMapper != null && mailboxItemMapper.findVisibleByUserAndMail(userId, mailId) == null) {
            throw new BusinessException(404, "邮件不存在或无权访问");
        }
        Map<String, Object> pluginConfig = Map.of();
        if (userSettingService != null) {
            UserSetting setting = userSettingService.ensure(userId);
            if (!Boolean.TRUE.equals(setting.getAiEnabled())) {
                return new AgentTaskResponse(task, "DISABLED", Map.of("message", "AI 插件已关闭"));
            }
            Map<String, Object> built = userSettingService.buildPluginConfig(setting, llmEnabled);
            if (built != null) {
                pluginConfig = built;
            }
        }
        return aiService.runMailTask(mailId, userId, task, pluginConfig);
    }
}
