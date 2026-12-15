package com.smartmail.agent;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-key;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=true",
        "smartmail.agentkey.filter.enabled=false",
        "smartmail.agent-keys.stub.keys[0].raw-key=smk_direct",
        "smartmail.agent-keys.stub.keys[0].key-id=key_direct",
        "smartmail.agent-keys.stub.keys[0].user-id=1",
        "smartmail.agent-keys.stub.keys[0].mailbox-id=21",
        "smartmail.agent-keys.stub.keys[0].mailbox-email=agent@example.net",
        "smartmail.agent-keys.stub.keys[0].send-policy=DIRECT",
        "smartmail.agent-keys.stub.keys[1].raw-key=smk_approval",
        "smartmail.agent-keys.stub.keys[1].key-id=key_approval",
        "smartmail.agent-keys.stub.keys[1].user-id=1",
        "smartmail.agent-keys.stub.keys[1].mailbox-id=22",
        "smartmail.agent-keys.stub.keys[1].mailbox-email=approval@example.net",
        "smartmail.agent-keys.stub.keys[1].send-policy=APPROVAL_REQUIRED",
        "smartmail.agent-keys.stub.keys[2].raw-key=smk_forbidden",
        "smartmail.agent-keys.stub.keys[2].key-id=key_forbidden",
        "smartmail.agent-keys.stub.keys[2].user-id=1",
        "smartmail.agent-keys.stub.keys[2].mailbox-id=23",
        "smartmail.agent-keys.stub.keys[2].mailbox-email=forbidden@example.net",
        "smartmail.agent-keys.stub.keys[2].send-policy=FORBIDDEN",
        "smartmail.agent-keys.stub.keys[3].raw-key=smk_revoked",
        "smartmail.agent-keys.stub.keys[3].key-id=key_revoked",
        "smartmail.agent-keys.stub.keys[3].user-id=1",
        "smartmail.agent-keys.stub.keys[3].mailbox-id=24",
        "smartmail.agent-keys.stub.keys[3].mailbox-email=revoked@example.net",
        "smartmail.agent-keys.stub.keys[3].send-policy=DIRECT",
        "smartmail.agent-keys.stub.keys[3].revoked=true"
})
@AutoConfigureMockMvc
class AgentKeyControllerTest {

    @Autowired MockMvc http;

    @Test
    void validatesDirectApprovalAndForbiddenKeys() throws Exception {
        http.perform(get("/api/v1/agent/key/validate").header("X-SMail-Key", "smk_direct"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyId").value("key_direct"))
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.mailbox.kind").value("CONNECTED"))
                .andExpect(jsonPath("$.data.mailbox.id").value(21))
                .andExpect(jsonPath("$.data.mailbox.email").value("agent@example.net"))
                .andExpect(jsonPath("$.data.sendPolicy").value("DIRECT"))
                .andExpect(jsonPath("$.data.permissions.send").value(true))
                .andExpect(jsonPath("$.data.permissions.directSend").value(true))
                .andExpect(jsonPath("$.data.permissions.approvalRequired").value(false));

        http.perform(get("/api/v1/agent/key/validate").header("X-SMail-Key", "smk_approval"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sendPolicy").value("APPROVAL_REQUIRED"))
                .andExpect(jsonPath("$.data.permissions.send").value(true))
                .andExpect(jsonPath("$.data.permissions.directSend").value(false))
                .andExpect(jsonPath("$.data.permissions.approvalRequired").value(true));

        http.perform(get("/api/v1/agent/key/validate").header("X-SMail-Key", "smk_forbidden"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sendPolicy").value("FORBIDDEN"))
                .andExpect(jsonPath("$.data.permissions.send").value(false));
    }

    @Test
    void rejectsMissingUnknownAndRevokedKeysWithoutLeakingDetails() throws Exception {
        http.perform(get("/api/v1/agent/key/validate"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        http.perform(get("/api/v1/agent/key/validate").header("X-SMail-Key", "smk_unknown"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        http.perform(get("/api/v1/agent/key/validate").header("X-SMail-Key", "smk_revoked"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }
}
