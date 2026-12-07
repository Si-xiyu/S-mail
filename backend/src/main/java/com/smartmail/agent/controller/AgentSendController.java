package com.smartmail.agent.controller;

import com.smartmail.agent.approval.ApprovalStatus;
import com.smartmail.agent.dto.AgentSendAcceptResponse;
import com.smartmail.agent.dto.AgentSendMailRequest;
import com.smartmail.agent.send.AgentSendService;
import com.smartmail.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 发信入口。发信规则由 Key 决定，请求不能指定发件邮箱。
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentSendController {

    private final AgentSendService sends;

    public AgentSendController(AgentSendService sends) {
        this.sends = sends;
    }

    @PostMapping("/mail/send")
    public ResponseEntity<ApiResponse<AgentSendAcceptResponse>> send(
            @RequestHeader(value = "X-SMail-Key", required = false) String rawKey,
            @Valid @RequestBody AgentSendMailRequest request) {
        AgentSendAcceptResponse response = sends.send(rawKey, request);
        HttpStatus status = ApprovalStatus.PENDING.equals(response.status())
                ? HttpStatus.ACCEPTED
                : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(response));
    }
}
