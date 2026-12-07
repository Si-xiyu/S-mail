package com.smartmail.agent.key;

import java.util.Optional;

/**
 * A03 尚未接入真实 Key 存储时的安全兜底：应用仍可启动，现有 Gmail/QQ
 * 和站内邮件功能不受影响，但所有 Agent Key 请求都会被拒绝。
 */
public final class DenyAllAgentKeyAuthorizer implements AgentKeyAuthorizer {

    @Override
    public Optional<AgentKeyPrincipal> authenticate(String rawKey) {
        return Optional.empty();
    }

    @Override
    public Optional<AgentKeyPrincipal> revalidate(String keyId) {
        return Optional.empty();
    }
}
