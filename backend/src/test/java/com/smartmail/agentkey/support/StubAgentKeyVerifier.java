package com.smartmail.agentkey.support;

import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.agentkey.service.AgentKeyVerification;
import com.smartmail.agentkey.service.AgentKeyVerifier;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.agentkey.service.SendPolicy;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reusable test double for the A04 approval flow. It mirrors the real verifier's
 * fields without a database, including ACTIVE/REVOKED transitions.
 *
 * <pre>{@code
 * StubAgentKeyVerifier verifier = StubAgentKeyVerifier.active(
 *         "smk_test", 3L, 1L, MailboxRef.account(12L), "agent@example.com",
 *         true, SendPolicy.APPROVAL_REQUIRED);
 * assertThat(verifier.verify("smk_test").valid()).isTrue();
 * verifier.revoke("smk_test");
 * assertThat(verifier.verify("smk_test").reason()).isEqualTo("KEY_REVOKED");
 * }</pre>
 */
public class StubAgentKeyVerifier implements AgentKeyVerifier {

    private final Map<String, AgentKeyVerification> keys = new LinkedHashMap<>();

    public static StubAgentKeyVerifier active(String rawKey,
                                              Long keyId,
                                              Long userId,
                                              MailboxRef mailbox,
                                              String mailboxAddress,
                                              boolean readAllowed,
                                              SendPolicy sendPolicy) {
        StubAgentKeyVerifier stub = new StubAgentKeyVerifier();
        stub.put(rawKey, new AgentKeyContext(
                keyId, userId, "stub key", prefix(rawKey), mailbox, mailboxAddress, "STUB",
                readAllowed, sendPolicy, "ACTIVE", LocalDateTime.now(), null, null, null
        ));
        return stub;
    }

    public void add(String rawKey, AgentKeyContext context) {
        put(rawKey, context);
    }

    public void revoke(String rawKey) {
        AgentKeyVerification current = keys.get(rawKey);
        if (current == null || current.context() == null) {
            return;
        }
        AgentKeyContext old = current.context();
        AgentKeyContext revoked = new AgentKeyContext(
                old.keyId(), old.userId(), old.name(), old.keyPrefix(), old.mailbox(),
                old.mailboxAddress(), old.mailboxProvider(), old.readAllowed(), old.sendPolicy(),
                "REVOKED", old.createdAt(), old.lastUsedAt(), LocalDateTime.now(), "stub revoke"
        );
        keys.put(rawKey, AgentKeyVerification.invalid("KEY_REVOKED", revoked));
    }

    @Override
    public AgentKeyVerification verify(String rawKey) {
        return keys.getOrDefault(rawKey, AgentKeyVerification.invalid("KEY_NOT_FOUND", null));
    }

    private void put(String rawKey, AgentKeyContext context) {
        keys.put(rawKey, AgentKeyVerification.valid(context));
    }

    private static String prefix(String rawKey) {
        return rawKey.substring(0, Math.min(16, rawKey.length()));
    }
}
