package com.smartmail.agent.key;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 开发与测试用替身，按原始 Key 查内存中的固定记录。撤销可通过
 * {@link #revoke(String)} 动态模拟，用于验证批准前重查授权。
 */
public class StubAgentKeyAuthorizer implements AgentKeyAuthorizer {

    private final ConcurrentMap<String, KeySpec> byRawKey = new ConcurrentHashMap<>();

    public StubAgentKeyAuthorizer(List<KeySpec> specs) {
        for (KeySpec spec : specs) {
            if (spec.rawKey() == null || spec.rawKey().isBlank()) {
                continue;
            }
            byRawKey.put(spec.rawKey(), spec);
        }
    }

    @Override
    public Optional<AgentKeyPrincipal> authenticate(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        KeySpec matched = null;
        for (var entry : byRawKey.entrySet()) {
            if (constantTimeEquals(entry.getKey(), rawKey)) {
                matched = entry.getValue();
                break;
            }
        }
        if (matched == null || matched.revoked()) {
            return Optional.empty();
        }
        return Optional.of(matched.principal());
    }

    @Override
    public Optional<AgentKeyPrincipal> revalidate(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            return Optional.empty();
        }
        return byRawKey.values().stream()
                .filter(spec -> keyId.equals(spec.principal().keyId()) && !spec.revoked())
                .findFirst()
                .map(KeySpec::principal);
    }

    /** 模拟 A03 修改 Key 发信规则后，审批执行前重查。 */
    public void updatePolicy(String keyId, SendPolicy policy) {
        byRawKey.replaceAll((raw, spec) -> keyId.equals(spec.principal().keyId())
                ? new KeySpec(spec.rawKey(), new AgentKeyPrincipal(
                        spec.principal().keyId(), spec.principal().userId(), spec.principal().mailboxKind(),
                        spec.principal().mailboxId(), spec.principal().mailboxEmail(), policy), spec.revoked())
                : spec);
    }

    /** 模拟 A03 撤销 Key 后，待审批请求执行前重查失败。 */
    public void revoke(String keyId) {
        byRawKey.replaceAll((raw, spec) -> keyId.equals(spec.principal().keyId())
                ? new KeySpec(spec.rawKey(), spec.principal(), true)
                : spec);
    }

    private static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }

    public record KeySpec(String rawKey, AgentKeyPrincipal principal, boolean revoked) {

        public static KeySpec from(StubAgentKeyProperties.Key key) {
            if (key.getKeyId() == null || key.getKeyId().isBlank()) {
                throw new IllegalArgumentException("替身 Key 必须提供 keyId");
            }
            if (key.getMailboxEmail() == null || key.getMailboxEmail().isBlank()) {
                throw new IllegalArgumentException("替身 Key 必须提供 mailboxEmail");
            }
            MailboxKind kind = MailboxKind.valueOf(key.getMailboxKind().trim().toUpperCase(Locale.ROOT));
            AgentKeyPrincipal principal = new AgentKeyPrincipal(
                    key.getKeyId(), key.getUserId(), kind, key.getMailboxId(),
                    key.getMailboxEmail().trim().toLowerCase(Locale.ROOT), SendPolicy.parse(key.getSendPolicy()));
            return new KeySpec(key.getRawKey(), principal, key.isRevoked());
        }
    }
}
