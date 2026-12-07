package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_outbound_retry;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-outbound-retry",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=false",
        "smartmail.server.delivery.mode=relay",
        "smartmail.server.delivery.relay-host=127.0.0.1",
        "smartmail.server.delivery.relay-starttls=false",
        "smartmail.server.delivery.poll-ms=100",
        "smartmail.server.delivery.max-attempts=2",
        "smartmail.server.delivery.retry-delay-ms=100",
        "smartmail.server.delivery.connection-timeout-ms=1000",
        "smartmail.server.delivery.timeout-ms=1000"
})
@AutoConfigureMockMvc
class OutboundRetryTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";
    private static final FlakyRelay RELAY = createRelay();

    @DynamicPropertySource
    static void relayPort(DynamicPropertyRegistry registry) {
        registry.add("smartmail.server.delivery.relay-port", RELAY::port);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void temporaryFailureForOneRecipientDoesNotStarveAnother() throws Exception {
        MvcResult created = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"retry-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).get("id").asText();

        MvcResult submitted = mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"aaa-bad@bad.test\",\"zzz-good@good.test\"],"
                                + "\"subject\":\"retry\",\"text\":\"x\"}"))
                .andExpect(status().isAccepted()).andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();

        JsonNode status = awaitStatus(id, submissionId, "PARTIAL");
        assertThat(status.get("recipientResults").findValuesAsText("status"))
                .containsExactlyInAnyOrder("FAILED", "DELIVERED");
        assertThat(status.get("recipientResults").findValuesAsText("status")).contains("DELIVERED");
        assertThat(RELAY.recipients().stream().filter(address -> address.contains("zzz-good@good.test")).count())
                .isEqualTo(1);
        assertThat(RELAY.recipients().stream().filter(address -> address.contains("aaa-bad@bad.test")).count())
                .isGreaterThanOrEqualTo(2);
    }

    private JsonNode awaitStatus(String mailboxId, String submissionId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            MvcResult result = mvc.perform(get(BASE + "/" + mailboxId + "/submissions/" + submissionId)
                            .header("X-SMail-Server-Token", TOKEN))
                    .andExpect(status().isOk()).andReturn();
            last = json.readTree(result.getResponse().getContentAsString());
            if (expected.equals(last.get("status").asText())) return last;
            Thread.sleep(100);
        }
        throw new AssertionError("submission did not reach " + expected + ": " + last);
    }

    private static FlakyRelay createRelay() {
        try {
            return new FlakyRelay();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
