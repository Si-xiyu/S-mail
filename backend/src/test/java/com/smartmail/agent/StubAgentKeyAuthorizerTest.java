package com.smartmail.agent;

import com.smartmail.agent.key.SendPolicy;
import com.smartmail.agent.key.StubAgentKeyAuthorizer;
import com.smartmail.agent.key.StubAgentKeyProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StubAgentKeyAuthorizerTest {

    @Test
    void authenticatesOnlyActiveKeysAndRevalidatesCurrentPolicy() {
        var direct = key("smk_direct", "key_direct", "DIRECT", false);
        var revoked = key("smk_revoked", "key_revoked", "APPROVAL_REQUIRED", true);
        var authorizer = new StubAgentKeyAuthorizer(java.util.List.of(
                direct, revoked, key("smk_forbidden", "key_forbidden", "FORBIDDEN", false)));

        assertThat(authorizer.authenticate("smk_direct")).get()
                .satisfies(principal -> {
                    assertThat(principal.keyId()).isEqualTo("key_direct");
                    assertThat(principal.mailboxEmail()).isEqualTo("agent@example.net");
                    assertThat(principal.sendPolicy()).isEqualTo(SendPolicy.DIRECT);
                });
        assertThat(authorizer.authenticate("smk_revoked")).isEmpty();
        assertThat(authorizer.authenticate("smk_unknown")).isEmpty();
        assertThat(authorizer.authenticate(null)).isEmpty();
        assertThat(authorizer.revalidate("key_direct")).isPresent();
        assertThat(authorizer.revalidate("key_revoked")).isEmpty();
    }

    @Test
    void revokeRemovesKeyFromAuthenticationAndRevalidation() {
        var authorizer = new StubAgentKeyAuthorizer(java.util.List.of(
                key("smk_approval", "key_approval", "APPROVAL_REQUIRED", false)));

        assertThat(authorizer.revalidate("key_approval")).isPresent();
        authorizer.revoke("key_approval");

        assertThat(authorizer.authenticate("smk_approval")).isEmpty();
        assertThat(authorizer.revalidate("key_approval")).isEmpty();
    }

    private StubAgentKeyAuthorizer.KeySpec key(String rawKey, String keyId, String policy, boolean revoked) {
        var properties = new StubAgentKeyProperties.Key();
        properties.setRawKey(rawKey);
        properties.setKeyId(keyId);
        properties.setUserId(7L);
        properties.setMailboxId(11L);
        properties.setMailboxEmail("Agent@Example.NET");
        properties.setSendPolicy(policy);
        properties.setRevoked(revoked);
        return StubAgentKeyAuthorizer.KeySpec.from(properties);
    }
}
