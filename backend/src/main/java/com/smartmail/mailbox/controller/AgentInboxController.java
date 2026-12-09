package com.smartmail.mailbox.controller;

import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.response.PageResponse;
import com.smartmail.mailbox.dto.MailboxItemResponse;
import com.smartmail.mailbox.service.AgentInboxService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * One-request feed for the Agent Mail "All" view. It aggregates every ACTIVE
 * native inbox owned by the current user and reuses the existing mailbox list DTO.
 */
@RestController
public class AgentInboxController {

    private final AgentInboxService agentInboxService;

    public AgentInboxController(AgentInboxService agentInboxService) {
        this.agentInboxService = agentInboxService;
    }

    @GetMapping("/api/v1/mailbox/agent-inbox")
    public ApiResponse<PageResponse<MailboxItemResponse>> list(
            @RequestParam(required = false) Long accountId,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize) {
        return ApiResponse.ok(agentInboxService.list(accountId, page, pageSize));
    }
}
