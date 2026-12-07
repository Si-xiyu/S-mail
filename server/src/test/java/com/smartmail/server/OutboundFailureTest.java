package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_outbound_failure;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-outbound-failure",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=false",
        "smartmail.server.delivery.mode=relay",
        "smartmail.server.delivery.relay-host=127.0.0.1",
        "smartmail.server.delivery.relay-starttls=false",
        "smartmail.server.delivery.poll-ms=100",
        "smartmail.server.delivery.max-attempts=1",
        "smartmail.server.delivery.connection-timeout-ms=1000",
        "smartmail.server.delivery.timeout-ms=1000"
})
@AutoConfigureMockMvc
class OutboundFailureTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";
    private static final int UNUSED_PORT = freePort();

    @org.springframework.test.context.DynamicPropertySource
    static void relayPort(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("smartmail.server.delivery.relay-port", () -> UNUSED_PORT);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void acceptedSubmissionCanFailDeliveryAndReportsFailure() throws Exception {
        JsonNode mailbox = create("failure-" + UUID.randomUUID().toString().substring(0, 8));
        String id = mailbox.get("id").asText();
        MvcResult submitted = mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"nobody@example.invalid\"],\"subject\":\"will fail\",\"text\":\"x\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();

        JsonNode status = awaitFailed(id, submissionId);
        assertThat(status.get("status").asText()).isEqualTo("FAILED");
        assertThat(status.get("lastError").asText()).isNotBlank();
        assertThat(status.get("deliveredAt").isNull()).isTrue();
    }

    private JsonNode awaitFailed(String mailboxId, String submissionId) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            MvcResult result = mvc.perform(get(BASE + "/" + mailboxId + "/submissions/" + submissionId)
                            .header("X-SMail-Server-Token", TOKEN))
                    .andExpect(status().isOk()).andReturn();
            last = json.readTree(result.getResponse().getContentAsString());
            if ("FAILED".equals(last.get("status").asText())) return last;
            Thread.sleep(100);
        }
        throw new AssertionError("submission did not fail: " + last);
    }

    private JsonNode create(String localPart) throws Exception {
        MvcResult result = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"" + localPart + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
