package com.smartmail.integration;

import com.smartmail.agent.key.AgentKeyAuthorizer;
import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.MailboxKind;
import com.smartmail.agent.key.SendPolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 把 A03 的 Key 存储接入 A04 的审批/发信校验契约。
 *
 * <p>原生邮箱复用 {@code mail_account.id} 作为 Core 邮箱 ID，因此 A03 的
 * {@code ACCOUNT} 类型同时覆盖已连接邮箱和原生邮箱；A04 侧按 CONNECTED 处理，
 * 由 ProviderMailService 根据实际 provider 路由到 Gmail/QQ/IMAP 或原生 Server。
 */
@Component
@ConditionalOnProperty(prefix = "smartmail.agent-keys.stub", name = "enabled", havingValue = "false", matchIfMissing = true)
public class CoreAgentKeyAuthorizer implements AgentKeyAuthorizer {
    private final com.smartmail.agentkey.service.AgentKeyService keys;

    public CoreAgentKeyAuthorizer(com.smartmail.agentkey.service.AgentKeyService keys) {
        this.keys = keys;
    }

    @Override
    public Optional<AgentKeyPrincipal> authenticate(String rawKey) {
        return toPrincipal(keys.verify(rawKey));
    }

    @Override
    public Optional<AgentKeyPrincipal> revalidate(String keyId) {
        try {
            return toPrincipal(keys.verifyById(Long.valueOf(keyId)));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private Optional<AgentKeyPrincipal> toPrincipal(
            com.smartmail.agentkey.service.AgentKeyVerification verification) {
        if (verification == null || !verification.valid() || verification.context() == null) {
            return Optional.empty();
        }
        var context = verification.context();
        if (!context.active() || context.mailbox() == null) {
            return Optional.empty();
        }
        MailboxKind kind = "NATIVE".equalsIgnoreCase(context.mailboxProvider())
                ? MailboxKind.NATIVE : MailboxKind.CONNECTED;
        // A04 的 ConnectedAgentMailboxGateway 目前覆盖所有经 ProviderMailService 的账号；
        // 原生邮箱也走同一 Provider 路由，因此统一按 CONNECTED 交给网关，避免被“尚未接入”拒绝。
        kind = MailboxKind.CONNECTED;
        return Optional.of(new AgentKeyPrincipal(
                String.valueOf(context.keyId()),
                context.userId(),
                kind,
                context.mailbox().id(),
                context.mailboxAddress(),
                map(context.sendPolicy())
        ));
    }

    private SendPolicy map(com.smartmail.agentkey.service.SendPolicy policy) {
        if (policy == null) return SendPolicy.FORBIDDEN;
        return switch (policy) {
            case ALLOWED -> SendPolicy.DIRECT;
            case APPROVAL_REQUIRED -> SendPolicy.APPROVAL_REQUIRED;
            case FORBIDDEN -> SendPolicy.FORBIDDEN;
        };
    }
}
