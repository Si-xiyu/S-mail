package com.smartmail.agent.controller;

import com.smartmail.agent.dto.AgentKeyValidationResponse;
import com.smartmail.agent.key.AgentKeyService;
import com.smartmail.common.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent Key 自检接口。外部 Agent 可先调用它确认 Key、绑定邮箱与发信规则，
 * 无需启动工作台。
 */
@RestController("agentKeyValidationController")
@RequestMapping("/api/v1/agent")
public class AgentKeyController {

    private final AgentKeyService keys;

    public AgentKeyController(AgentKeyService keys) {
        this.keys = keys;
    }

    @GetMapping("/key/validate")
    public ApiResponse<AgentKeyValidationResponse> validate(
            @RequestHeader(value = "X-SMail-Key", required = false) String rawKey) {
        return ApiResponse.ok(AgentKeyValidationResponse.from(keys.authenticate(rawKey)));
    }
}
