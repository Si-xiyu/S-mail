package com.smartmail.agent.key;

import com.smartmail.common.exception.BusinessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 将请求头中的 Agent Key 解析为可信身份。缺失或无效 Key 统一返回 401。
 */
@Service("agentKeyAuthenticationService")
public class AgentKeyService {

    private final AgentKeyAuthorizer authorizer;

    public AgentKeyService(ObjectProvider<AgentKeyAuthorizer> authorizers) {
        // A03 接入前没有 Authorizer 时不能让整个后端启动失败，降级为拒绝所有 Key。
        this.authorizer = authorizers.getIfAvailable(DenyAllAgentKeyAuthorizer::new);
    }

    public AgentKeyPrincipal authenticate(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new BusinessException(401, "缺少 Agent Key，请在 X-SMail-Key 请求头中提供");
        }
        return authorizer.authenticate(rawKey)
                .orElseThrow(() -> new BusinessException(401, "Agent Key 无效或已撤销"));
    }

    public AgentKeyPrincipal revalidate(String keyId) {
        return authorizer.revalidate(keyId)
                .orElseThrow(() -> new BusinessException(401, "Agent Key 已撤销或绑定邮箱已失效"));
    }

    /** 审批执行前的授权重查，允许调用方把无效 Key 转成审批状态而不是直接抛错。 */
    public java.util.Optional<AgentKeyPrincipal> findRevalidated(String keyId) {
        return authorizer.revalidate(keyId);
    }
}
