package com.smartmail.agent;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A03 尚未接入真实 Key 存储、且替身关闭时，应用必须仍能启动，
 * 现有邮件入口不受影响，Agent Key 请求则安全拒绝。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-key-fallback;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=false"
})
@AutoConfigureMockMvc
class AgentKeyFallbackStartupTest {

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;

    @Test
    void startsWithoutAuthorizerAndDeniesAgentKeys() throws Exception {
        http.perform(get("/actuator/health"))
                .andExpect(status().isOk());
        var login = http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/auth/login").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", "demo@smartmail.local",
                                "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = "Bearer " + json.readTree(login.getContentAsString()).path("data").path("token").asText();
        http.perform(get("/api/v1/agent/health").header("Authorization", token))
                .andExpect(status().isOk());
        http.perform(get("/api/v1/agent/key/validate").header("X-SMail-Key", "smk_unknown"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }
}
