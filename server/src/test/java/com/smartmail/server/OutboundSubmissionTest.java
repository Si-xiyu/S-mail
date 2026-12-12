package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.service.SmtpSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_outbound;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-outbound",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=true",
        "smartmail.server.smtp.host=127.0.0.1",
        "smartmail.server.delivery.mode=relay",
        "smartmail.server.delivery.relay-host=127.0.0.1",
        "smartmail.server.delivery.relay-starttls=false",
        "smartmail.server.delivery.poll-ms=100",
        "smartmail.server.delivery.max-attempts=2"
})
@AutoConfigureMockMvc
class OutboundSubmissionTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";
    private static final int SMTP_PORT = freePort();

    @DynamicPropertySource
    static void smtpPort(DynamicPropertyRegistry registry) {
        registry.add("smartmail.server.smtp.port", () -> SMTP_PORT);
        registry.add("smartmail.server.delivery.relay-port", () -> SMTP_PORT);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void warnsOnlyWhenLocalRelayUsesTheInboundPort(CapturedOutput output) {
        var config = new NativeServerProperties();
        config.getSmtp().setHost("0.0.0.0");
        config.getSmtp().setPort(25);
        config.getDelivery().setMode("relay");
        config.getDelivery().setRelayHost("127.0.0.1");
        config.getDelivery().setRelayPort(587);
        new SmtpSender(config);
        assertThat(output.getAll()).doesNotContain("SMARTMAIL_NATIVE_RELAY_HOST");

        config.getDelivery().setRelayPort(25);
        new SmtpSender(config);
        assertThat(output.getAll()).contains("SMARTMAIL_NATIVE_RELAY_HOST", "inbound SMTP");
    }

    @Test
    void submitDeliversThroughRelayAndRecipientReadsMail() throws Exception {
        JsonNode sender = create("sender-" + suffix());
        JsonNode recipient = create("recipient-" + suffix());
        String senderId = sender.get("id").asText();
        String recipientId = recipient.get("id").asText();
        String senderAddress = sender.get("address").asText();
        String recipientAddress = recipient.get("address").asText();
        String key = UUID.randomUUID().toString();
        String body = "{\"to\":[\"" + recipientAddress + "\"],\"subject\":\"Native outbound\","
                + "\"text\":\"hello from native server\",\"html\":\"<p>hello from native server</p>\","
                + "\"attachments\":[{\"filename\":\"note.txt\",\"contentType\":\"text/plain\","
                + "\"contentBase64\":\"" + Base64.getEncoder().encodeToString("outbound note".getBytes(StandardCharsets.UTF_8)) + "\"}]}";

        MvcResult submitted = mvc.perform(post(BASE + "/" + senderId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();

        JsonNode delivered = awaitStatus(senderId, submissionId, "DELIVERED");
        assertThat(delivered.get("attempts").asInt()).isPositive();
        assertThat(delivered.get("rfcMessageId").asText()).contains("@smail.test");
        assertThat(delivered.get("recipientResults").get(0).get("status").asText()).isEqualTo("DELIVERED");
        String rfcMessageId = delivered.get("rfcMessageId").asText();

        mvc.perform(get(BASE + "/" + recipientId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].subject").value("Native outbound"))
                .andExpect(jsonPath("$.items[0].from.address").value(senderAddress))
                .andExpect(jsonPath("$.items[0].hasAttachment").value(true));

        MvcResult list = mvc.perform(get(BASE + "/" + recipientId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andReturn();
        String messageId = json.readTree(list.getResponse().getContentAsString())
                .get("items").get(0).get("id").asText();
        MvcResult raw = mvc.perform(get(BASE + "/" + recipientId + "/messages/" + messageId + "/raw")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk()).andReturn();
        assertThat(new String(raw.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .contains("Message-ID: " + rfcMessageId);
        MvcResult detail = mvc.perform(get(BASE + "/" + recipientId + "/messages/" + messageId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rfcMessageId").value(rfcMessageId))
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("hello from native server")))
                .andExpect(jsonPath("$.attachments[0].filename").value("note.txt"))
                .andReturn();
        String attachmentId = json.readTree(detail.getResponse().getContentAsString())
                .get("attachments").get(0).get("id").asText();
        MvcResult download = mvc.perform(get(BASE + "/" + recipientId + "/messages/" + messageId
                                + "/attachments/" + attachmentId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(download.getResponse().getContentAsByteArray())
                .isEqualTo("outbound note".getBytes(StandardCharsets.UTF_8));

        // Same idempotency key returns the original submission and does not send again.
        mvc.perform(post(BASE + "/" + senderId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.submissionId").value(submissionId));
        mvc.perform(get(BASE + "/" + recipientId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void deletedMailboxRejectsSubmissionAndOldSubmissionIsGone() throws Exception {
        JsonNode sender = create("gone-" + suffix());
        JsonNode recipient = create("target-" + suffix());
        String senderId = sender.get("id").asText();
        String recipientAddress = recipient.get("address").asText();
        String body = "{\"to\":[\"" + recipientAddress + "\"],\"subject\":\"before delete\",\"text\":\"x\"}";
        MvcResult submitted = mvc.perform(post(BASE + "/" + senderId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();
        awaitStatus(senderId, submissionId, "DELIVERED");

        mvc.perform(delete(BASE + "/" + senderId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + sender.get("address").asText() + "\"}"))
                .andExpect(status().isOk());

        mvc.perform(post(BASE + "/" + senderId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isGone());
        mvc.perform(get(BASE + "/" + senderId + "/submissions/" + submissionId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone());
    }

    @Test
    void validatesRecipientsAndAttachmentBase64() throws Exception {
        JsonNode sender = create("validate-" + suffix());
        String id = sender.get("id").asText();
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[],\"subject\":\"x\",\"text\":\"y\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"not-an-address\"],\"subject\":\"x\",\"text\":\"y\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RECIPIENT"));
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"a@b.test\"],\"subject\":\"x\",\"text\":\"y\","
                                + "\"attachments\":[{\"filename\":\"a.txt\",\"contentBase64\":\"%%%\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"friends: a@b.test, c@d.test;\"],\"subject\":\"x\",\"text\":\"y\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RECIPIENT"));
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"a@b.test\"],\"subject\":\"" + "x".repeat(999)
                                + "\",\"text\":\"y\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"a@b.test\"],\"subject\":\"x\",\"text\":\"y\","
                                + "\"attachments\":[null]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post(BASE + "/" + id + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .header("Transfer-Encoding", "chunked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":[\"a@b.test\"],\"subject\":\"x\",\"text\":\"y\"}"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("MESSAGE_TOO_LARGE"));
    }

    @Test
    void bccIsDeliveredAsEnvelopeButNotLeakedInHeadersAndUtf8RoundTrips() throws Exception {
        JsonNode sender = create("utf8-sender-" + suffix());
        JsonNode to = create("utf8-to-" + suffix());
        JsonNode bcc = create("utf8-bcc-" + suffix());
        String senderId = sender.get("id").asText();
        String body = "{\"to\":[\"" + to.get("address").asText() + "\"],"
                + "\"bcc\":[\"" + bcc.get("address").asText() + "\"],"
                + "\"subject\":\"中文主题 / native\",\"text\":\"你好，这是原生邮箱\"}";
        MvcResult submitted = mvc.perform(post(BASE + "/" + senderId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();
        awaitStatus(senderId, submissionId, "DELIVERED");

        mvc.perform(get(BASE + "/" + bcc.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
        MvcResult toList = mvc.perform(get(BASE + "/" + to.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].subject").value("中文主题 / native"))
                .andReturn();
        String toMessageId = json.readTree(toList.getResponse().getContentAsString())
                .get("items").get(0).get("id").asText();
        mvc.perform(get(BASE + "/" + to.get("id").asText() + "/messages/" + toMessageId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("你好，这是原生邮箱")));

        MvcResult list = mvc.perform(get(BASE + "/" + to.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andReturn();
        String messageId = json.readTree(list.getResponse().getContentAsString())
                .get("items").get(0).get("id").asText();
        MvcResult raw = mvc.perform(get(BASE + "/" + to.get("id").asText() + "/messages/" + messageId + "/raw")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk()).andReturn();
        String rawText = new String(raw.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(rawText).doesNotContainIgnoringCase("\nBcc:");
    }

    @Test
    void partialDeliveryKeepsSuccessfulRecipientAndReportsFailure() throws Exception {
        JsonNode sender = create("partial-sender-" + suffix());
        JsonNode recipient = create("partial-recipient-" + suffix());
        String senderId = sender.get("id").asText();
        String body = "{\"to\":[\"" + recipient.get("address").asText()
                + "\",\"unknown@example.invalid\"],\"subject\":\"partial\",\"text\":\"x\"}";
        MvcResult submitted = mvc.perform(post(BASE + "/" + senderId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn();
        String submissionId = json.readTree(submitted.getResponse().getContentAsString())
                .get("submissionId").asText();
        JsonNode status = awaitStatus(senderId, submissionId, "PARTIAL");
        assertThat(status.get("recipientResults").size()).isEqualTo(2);
        assertThat(status.get("recipientResults").findValuesAsText("status")).contains("DELIVERED", "FAILED");
        assertThat(status.get("recipientResults").findValuesAsText("lastError"))
                .anySatisfy(error -> assertThat(error).contains("SMARTMAIL_NATIVE_RELAY_HOST", "inbound SMTP"));
        assertThat(status.path("attempts").asInt()).isEqualTo(1);
        mvc.perform(get(BASE + "/" + recipient.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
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

    private JsonNode create(String localPart) throws Exception {
        MvcResult result = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"" + localPart + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
