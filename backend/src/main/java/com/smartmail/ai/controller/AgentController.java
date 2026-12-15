package com.smartmail.ai.controller;

import com.smartmail.ai.dto.AgentActionExecuteRequest;
import com.smartmail.ai.dto.AgentActionExecuteResponse;
import com.smartmail.ai.dto.AgentChatRequest;
import com.smartmail.ai.dto.AgentChatResponse;
import com.smartmail.ai.dto.AgentHealthResponse;
import com.smartmail.ai.service.AgentFacadeService;
import com.smartmail.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {
    private final AgentFacadeService agentFacadeService;

    public AgentController(AgentFacadeService agentFacadeService) {
        this.agentFacadeService = agentFacadeService;
    }

    @GetMapping("/health")
    public ApiResponse<AgentHealthResponse> health() {
        return ApiResponse.ok(agentFacadeService.health());
    }

    @PostMapping("/chat")
    public ApiResponse<AgentChatResponse> chat(@Valid @RequestBody AgentChatRequest request) {
        return ApiResponse.ok(agentFacadeService.chat(request));
    }

    @PostMapping("/actions/execute")
    public ApiResponse<AgentActionExecuteResponse> executeAction(@Valid @RequestBody AgentActionExecuteRequest request) {
        return ApiResponse.ok(agentFacadeService.executeAction(request));
    }
}
