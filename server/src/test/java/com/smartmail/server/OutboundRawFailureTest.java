package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.domain.Submission;
import com.smartmail.server.repository.NativeMailRepository;
import com.smartmail.server.service.DeliveryService;
import com.smartmail.server.storage.MessageStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_outbound_raw_failure;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-outbound-raw-failure",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=false",
        "smartmail.server.delivery.mode=disabled",
        "smartmail.server.delivery.max-attempts=1"
})
@AutoConfigureMockMvc
class OutboundRawFailureTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired NativeMailRepository repository;
    @Autowired MessageStorage storage;
    @Autowired DeliveryService deliveryService;

    @Test
    void missingRawFileEventuallyMarksRecipientFailedInsteadOfLooping() throws Exception {
        MvcResult created = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"raw-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).get("id").asText();
        MvcResult submitted = mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"nobody@example.invalid\"],\"subject\":\"missing raw\",\"text\":\"x\"}"))
                .andExpect(status().isAccepted()).andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();
        var submission = repository.findSubmission(submissionId).orElseThrow();
        storage.delete(submission.rawPath());

        deliveryService.deliver(submission);

        mvc.perform(get(BASE + "/" + id + "/submissions/" + submissionId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.recipientResults[0].status").value("FAILED"));
        assertThat(repository.findSubmission(submissionId).orElseThrow().status()).isEqualTo("FAILED");
        assertThat(storage.exists(submission.rawPath())).isFalse();
    }
    @Test
    void expiredWorkerCannotOverwriteNewLeaseResult() throws Exception {
        MvcResult created = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"lease-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).get("id").asText();
        MvcResult submitted = mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"nobody@example.invalid\"],\"subject\":\"lease\",\"text\":\"x\"}"))
                .andExpect(status().isAccepted()).andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();
        long now = System.currentTimeMillis();
        assertThat(repository.claimSubmission(submissionId, "old-token", now)).isEqualTo(1);
        repository.requeueStaleDelivering(now + 1000, now);
        assertThat(repository.claimSubmission(submissionId, "new-token", now + 2000)).isEqualTo(1);
        String address = repository.listSubmissionRecipients(submissionId).get(0).address();
        assertThat(repository.updateSubmissionRecipient(submissionId, address, "FAILED", 1,
                "old worker", "old-token")).isZero();
        assertThat(repository.listSubmissionRecipients(submissionId).get(0).status()).isEqualTo("PENDING");
        assertThat(repository.updateSubmissionRecipient(submissionId, address, "DELIVERED", 1,
                null, "new-token")).isEqualTo(1);
        Submission stale = withStatus(repository.findSubmission(submissionId).orElseThrow(), "FAILED", now);
        assertThat(repository.updateSubmissionIfDelivering(stale, "old-token")).isZero();
        assertThat(repository.updateSubmissionIfDelivering(stale, "new-token")).isEqualTo(1);
    }

    private static Submission withStatus(Submission value, String status, long updatedAt) {
        return new Submission(value.id(), value.mailboxId(), value.idempotencyKey(), value.rfcMessageId(),
                value.envelopeFrom(), value.recipientsJson(), value.subject(), value.rawPath(), status,
                value.attempts() + 1, null, updatedAt, value.createdAt(), updatedAt, null);
    }

}
