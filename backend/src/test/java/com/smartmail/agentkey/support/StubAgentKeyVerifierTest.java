package com.smartmail.agentkey.support;

import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.agentkey.service.SendPolicy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StubAgentKeyVerifierTest {

    @Test
    void approvalTestDoubleCanSwitchBetweenActiveAndRevoked() {
        StubAgentKeyVerifier verifier = StubAgentKeyVerifier.active(
                "smk_stub", 3L, 1L, MailboxRef.account(12L), "agent@example.com",
                true, SendPolicy.APPROVAL_REQUIRED);

        assertThat(verifier.verify("smk_stub").valid()).isTrue();
        assertThat(verifier.verify("smk_stub").context().requiresApproval()).isTrue();
        assertThat(verifier.verify("missing").reason()).isEqualTo("KEY_NOT_FOUND");

        verifier.revoke("smk_stub");

        assertThat(verifier.verify("smk_stub").valid()).isFalse();
        assertThat(verifier.verify("smk_stub").reason()).isEqualTo("KEY_REVOKED");
        assertThat(verifier.verify("smk_stub").context().mailbox().id()).isEqualTo(12L);
    }
}
