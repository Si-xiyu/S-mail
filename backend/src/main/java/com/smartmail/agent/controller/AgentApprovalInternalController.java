package com.smartmail.agent.controller;

import com.smartmail.agent.approval.AgentApprovalService;
import com.smartmail.agent.dto.CancelByKeyRequest;
import com.smartmail.agent.dto.InternalCancelByMailboxRequest;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 给 A03（撤销 Key）和 A05（删除原生邮箱）使用的内部取消接口。
 * 与现有内部工具一致，通过 X-Internal-Token 限定在受控网络调用。
 */
@RestController
@RequestMapping("/internal/v1/agent/send-requests")
public class AgentApprovalInternalController {

    private static final String DEV_DEFAULT_TOKEN = "smartmail-internal-dev-token";

    private final AgentApprovalService approvals;
    private final String internalToken;
    private final Environment environment;

    public AgentApprovalInternalController(AgentApprovalService approvals,
                                           @Value("${smartmail.internal-token}") String internalToken,
                                           Environment environment) {
        this.approvals = approvals;
        this.internalToken = internalToken;
        this.environment = environment;
    }

    @PostMapping("/cancel-by-mailbox")
    public ApiResponse<Map<String, Integer>> cancelByMailbox(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @Valid @RequestBody InternalCancelByMailboxRequest request) {
        verify(token);
        int cancelled = approvals.cancelByMailbox(request.userId(), request.mailboxId(), request.reason());
        return ApiResponse.ok(Map.of("cancelled", cancelled));
    }

    @PostMapping("/cancel-by-key")
    public ApiResponse<Map<String, Integer>> cancelByKey(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @Valid @RequestBody CancelByKeyRequest request) {
        verify(token);
        return ApiResponse.ok(Map.of("cancelled", approvals.cancelByKey(request.keyId(), request.reason())));
    }

    private void verify(String token) {
        if (internalToken == null || internalToken.isBlank()) {
            throw new BusinessException(403, "内部令牌未配置");
        }
        if (token == null || token.isBlank()
                || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                internalToken.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(403, "内部令牌无效");
        }
        // 非开发环境禁止继续使用源码中的共享默认令牌，避免内部取消入口被误暴露。
        if (!environment.acceptsProfiles(Profiles.of("dev")) && DEV_DEFAULT_TOKEN.equals(internalToken)) {
            throw new BusinessException(403, "生产环境必须配置独立的内部令牌");
        }
    }
}
