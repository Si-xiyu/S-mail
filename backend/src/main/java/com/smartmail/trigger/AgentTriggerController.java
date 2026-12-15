package com.smartmail.trigger;

import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.trigger.dto.AgentTriggerRequest;
import com.smartmail.trigger.dto.AgentTriggerView;
import com.smartmail.trigger.dto.TriggerFireResult;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工作台账户级触发器管理。所有操作以登录用户收敛；跨用户一律 404。
 */
@RestController
@RequestMapping("/api/v1/agent-triggers")
public class AgentTriggerController {

    private final AgentTriggerService triggers;

    public AgentTriggerController(AgentTriggerService triggers) {
        this.triggers = triggers;
    }

    @GetMapping
    public ApiResponse<List<AgentTriggerView>> list() {
        return ApiResponse.ok(triggers.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<AgentTriggerView> create(@RequestBody(required = false) AgentTriggerRequest request) {
        return ApiResponse.ok(triggers.create(UserContext.requireUserId(), request));
    }

    @PatchMapping("/{triggerId}")
    public ApiResponse<AgentTriggerView> update(@PathVariable Long triggerId,
                                                @RequestBody(required = false) AgentTriggerRequest request) {
        return ApiResponse.ok(triggers.update(UserContext.requireUserId(), triggerId, request));
    }

    @DeleteMapping("/{triggerId}")
    public ApiResponse<Void> delete(@PathVariable Long triggerId) {
        triggers.delete(UserContext.requireUserId(), triggerId);
        return ApiResponse.ok();
    }

    @PostMapping("/{triggerId}/test")
    public ApiResponse<TriggerFireResult> test(@PathVariable Long triggerId) {
        return ApiResponse.ok(triggers.test(UserContext.requireUserId(), triggerId));
    }
}
