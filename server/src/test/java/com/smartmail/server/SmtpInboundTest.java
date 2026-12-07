package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.smtp.NativeSmtpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_smtp;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-smtp",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=true",
        "smartmail.server.smtp.port=0",
        "smartmail.server.smtp.hostname=mx.smail.test",
        "smartmail.server.delivery.mode=disabled"
})
@AutoConfigureMockMvc
class SmtpInboundTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired NativeSmtpServer smtp;
    @Autowired JdbcTemplate jdbc;

    @Test
    void acceptsMailForActiveMailboxAndRejectsUnknownRcpt() throws Exception {
        JsonNode mailbox = create("inbox-" + suffix());
        String address = mailbox.get("address").asText();
        String messageId = "<" + UUID.randomUUID() + "@gmail.com>";
        String raw = rawMessage(address, "Hello native", "Body from Gmail", messageId);

        assertThat(smtp.getPort()).isPositive();
        String result;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            result = client.deliver("alice@gmail.com", address, raw);
        }
        assertThat(result).startsWith("250 2.0.0");

        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].subject").value("Hello native"))
                .andExpect(jsonPath("$.items[0].hasAttachment").value(false));

        String detailId = firstMessageId(mailbox.get("id").asText());
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages/" + detailId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value(containsString("Body from Gmail")))
                .andExpect(jsonPath("$.from.address").value("alice@gmail.com"));
        MvcResult rawResult = mvc.perform(get(BASE + "/" + mailbox.get("id").asText()
                                + "/messages/" + detailId + "/raw")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk()).andReturn();
        String rawText = new String(rawResult.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(rawText).contains("Received: from test.local");
        assertThat(rawText).contains("Return-Path: <alice@gmail.com>");

        String rcpt;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            rcpt = client.rcptReply("nobody@smail.test");
        }
        assertThat(rcpt).isEqualTo("550 5.1.1 User unknown");

        // Redelivery of the same Message-ID is deduplicated.
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, raw)).startsWith("250");
        }
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void deletedAddressIsRejectedAtRcptAndRecreatedMailboxOnlySeesNewMail() throws Exception {
        JsonNode first = create("rebuild-" + suffix());
        String oldId = first.get("id").asText();
        String address = first.get("address").asText();
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, rawMessage(address, "old", "old body",
                    "<" + UUID.randomUUID() + "@gmail.com>"))).startsWith("250");
        }
        mvc.perform(delete(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isOk());

        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.rcptReply(address)).isEqualTo("550 5.1.1 User unknown");
        }

        JsonNode second = create(address.substring(0, address.indexOf('@')));
        String newId = second.get("id").asText();
        assertThat(newId).isNotEqualTo(oldId);
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, rawMessage(address, "new", "new body",
                    "<" + UUID.randomUUID() + "@gmail.com>"))).startsWith("250");
        }

        mvc.perform(get(BASE + "/" + newId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].subject").value("new"));
        mvc.perform(get(BASE + "/" + oldId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone());

        // Old deletion retry must not remove the rebuilt mailbox.
        mvc.perform(delete(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyDeleted").value(true));
        mvc.perform(get(BASE + "/" + newId).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    void storesAndServesAttachment() throws Exception {
        JsonNode mailbox = create("attach-" + suffix());
        String address = mailbox.get("address").asText();
        String boundary = "BOUND-" + UUID.randomUUID();
        String raw = "From: Alice <alice@gmail.com>\r\n"
                + "To: " + address + "\r\n"
                + "Subject: With attachment\r\n"
                + "Message-ID: <" + UUID.randomUUID() + "@gmail.com>\r\n"
                + "Date: Mon, 1 Jan 2024 00:00:00 +0000\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n"
                + "\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n"
                + "\r\n"
                + "attached body\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: text/plain; name=\"note.txt\"\r\n"
                + "Content-Disposition: attachment; filename=\"note.txt\"\r\n"
                + "Content-Transfer-Encoding: base64\r\n"
                + "\r\n"
                + "aGVsbG8gbm90ZQ==\r\n"
                + "--" + boundary + "--\r\n";
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, raw)).startsWith("250");
        }
        String mailboxId = mailbox.get("id").asText();
        String messageId = firstMessageId(mailboxId);
        MvcResult detail = mvc.perform(get(BASE + "/" + mailboxId + "/messages/" + messageId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attachments.length()").value(1))
                .andExpect(jsonPath("$.attachments[0].filename").value("note.txt"))
                .andReturn();
        String attachmentId = json.readTree(detail.getResponse().getContentAsString())
                .get("attachments").get(0).get("id").asText();
        MvcResult download = mvc.perform(get(BASE + "/" + mailboxId + "/messages/" + messageId
                                + "/attachments/" + attachmentId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(download.getResponse().getContentAsByteArray())
                .isEqualTo("hello note".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void interruptedOldDeletionCannotDeleteRebuiltMailbox() throws Exception {
        String local = "interrupt-" + suffix();
        JsonNode first = create(local);
        String oldId = first.get("id").asText();
        String address = first.get("address").asText();
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address,
                    rawMessage(address, "before delete", "body", "<" + UUID.randomUUID() + "@gmail.com>")))
                    .startsWith("250");
        }
        // Simulate a crash after the claim was released but before data purge completed.
        jdbc.update("UPDATE native_mailbox SET status = 'DELETING' WHERE id = ?", oldId);
        jdbc.update("DELETE FROM native_mailbox_claim WHERE mailbox_id = ?", oldId);

        JsonNode second = create(local);
        String newId = second.get("id").asText();
        assertThat(newId).isNotEqualTo(oldId);
        mvc.perform(delete(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + newId).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address,
                    rawMessage(address, "after rebuild", "body", "<" + UUID.randomUUID() + "@gmail.com>")))
                    .startsWith("250");
        }
        mvc.perform(get(BASE + "/" + newId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void deletionRetryHealsClaimLeftByCrash() throws Exception {
        String local = "stale-" + suffix();
        JsonNode first = create(local);
        String oldId = first.get("id").asText();
        String address = first.get("address").asText();
        // Simulate a crash after status changed to DELETING but before the claim row was removed.
        jdbc.update("UPDATE native_mailbox SET status = 'DELETING' WHERE id = ?", oldId);
        mvc.perform(delete(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"));
        JsonNode second = create(local);
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address,
                    rawMessage(address, "after stale claim", "body", "<" + UUID.randomUUID() + "@gmail.com>")))
                    .startsWith("250");
        }
        mvc.perform(get(BASE + "/" + second.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void deletingOneOfSeveralAcceptedRecipientsReturnsTemporaryFailureWithoutPartialStore() throws Exception {
        JsonNode first = create("multi-a-" + suffix());
        JsonNode second = create("multi-b-" + suffix());
        String firstAddress = first.get("address").asText();
        String secondAddress = second.get("address").asText();
        String raw = rawMessage(secondAddress, "multi", "body", "<" + UUID.randomUUID() + "@gmail.com>");
        String reply;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            client.envelope("alice@gmail.com", firstAddress, secondAddress);
            mvc.perform(delete(BASE + "/" + first.get("id").asText())
                            .header("X-SMail-Server-Token", TOKEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmAddress\":\"" + firstAddress + "\"}"))
                    .andExpect(status().isOk());
            reply = client.data(raw);
        }
        assertThat(reply).startsWith("451 4.3.0");
        mvc.perform(get(BASE + "/" + second.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void incompleteDataTerminatorDoesNotStoreMessage() throws Exception {
        JsonNode mailbox = create("incomplete-" + suffix());
        String address = mailbox.get("address").asText();
        String raw = rawMessage(address, "incomplete", "body", "<" + UUID.randomUUID() + "@gmail.com>");
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            client.envelope("alice@gmail.com", address);
            client.writeIncompleteData(raw);
        }
        Thread.sleep(200);
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void deletingRecipientAfterDataCommandRollsBackAllRecipients() throws Exception {
        JsonNode first = create("atomic-a-" + suffix());
        JsonNode second = create("atomic-b-" + suffix());
        String firstAddress = first.get("address").asText();
        String secondAddress = second.get("address").asText();
        String raw = rawMessage(firstAddress, "atomic", "body", "<" + UUID.randomUUID() + "@gmail.com>");
        String result;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            client.envelope("alice@gmail.com", firstAddress, secondAddress);
            assertThat(client.dataCommand()).startsWith("354");
            mvc.perform(delete(BASE + "/" + second.get("id").asText())
                            .header("X-SMail-Server-Token", TOKEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmAddress\":\"" + secondAddress + "\"}"))
                    .andExpect(status().isOk());
            result = client.sendDataBody(raw);
        }
        assertThat(result).startsWith("451 4.3.0");
        mvc.perform(get(BASE + "/" + first.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get(BASE + "/" + second.get("id").asText())
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone());
    }

    @Test
    void messageWithoutMessageIdIsDeduplicatedAcrossRetries() throws Exception {
        JsonNode mailbox = create("nomsgid-" + suffix());
        String address = mailbox.get("address").asText();
        String raw = "From: Alice <alice@gmail.com>\r\n"
                + "To: " + address + "\r\n"
                + "Subject: no message id\r\n"
                + "Date: Mon, 1 Jan 2024 00:00:00 +0000\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                + "same raw body\r\n";
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, raw)).startsWith("250");
        }
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, raw)).startsWith("250");
        }
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void namedTextPartWithoutDispositionIsStoredAsAttachment() throws Exception {
        JsonNode mailbox = create("named-text-" + suffix());
        String address = mailbox.get("address").asText();
        String boundary = "BOUND-" + UUID.randomUUID();
        String raw = "From: Alice <alice@gmail.com>\r\n"
                + "To: " + address + "\r\n"
                + "Subject: named text\r\n"
                + "Message-ID: <" + UUID.randomUUID() + "@gmail.com>\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                + "body\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: text/plain; name=\"note.txt\"\r\n\r\n"
                + "named attachment\r\n"
                + "--" + boundary + "--\r\n";
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            assertThat(client.deliver("alice@gmail.com", address, raw)).startsWith("250");
        }
        String mailboxId = mailbox.get("id").asText();
        String messageId = firstMessageId(mailboxId);
        mvc.perform(get(BASE + "/" + mailboxId + "/messages/" + messageId)
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attachments.length()").value(1))
                .andExpect(jsonPath("$.attachments[0].filename").value("note.txt"));
    }

    @Test
    void tooManyAttachmentsAreRejectedWith552() throws Exception {
        JsonNode mailbox = create("many-attach-" + suffix());
        String address = mailbox.get("address").asText();
        String boundary = "BOUND-" + UUID.randomUUID();
        StringBuilder raw = new StringBuilder("From: Alice <alice@gmail.com>\r\n")
                .append("To: ").append(address).append("\r\n")
                .append("Subject: many attachments\r\n")
                .append("Message-ID: <").append(UUID.randomUUID()).append("@gmail.com>\r\n")
                .append("MIME-Version: 1.0\r\n")
                .append("Content-Type: multipart/mixed; boundary=\"").append(boundary).append("\"\r\n\r\n")
                .append("--").append(boundary).append("\r\n")
                .append("Content-Type: text/plain; charset=UTF-8\r\n\r\nbody\r\n");
        for (int i = 0; i < 51; i++) {
            raw.append("--").append(boundary).append("\r\n")
                    .append("Content-Type: text/plain; name=\"a").append(i).append(".txt\"\r\n")
                    .append("Content-Disposition: attachment; filename=\"a").append(i).append(".txt\"\r\n\r\n")
                    .append("x\r\n");
        }
        raw.append("--").append(boundary).append("--\r\n");
        String result;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            result = client.deliver("alice@gmail.com", address, raw.toString());
        }
        assertThat(result).startsWith("552 5.3.4");
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(0));
    }

    private JsonNode create(String localPart) throws Exception {
        MvcResult result = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"" + localPart + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String firstMessageId(String mailboxId) throws Exception {
        MvcResult result = mvc.perform(get(BASE + "/" + mailboxId + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("items").get(0).get("id").asText();
    }

    private static String rawMessage(String to, String subject, String body, String messageId) {
        return "From: Alice <alice@gmail.com>\r\n"
                + "To: " + to + "\r\n"
                + "Subject: " + subject + "\r\n"
                + "Message-ID: " + messageId + "\r\n"
                + "Date: Mon, 1 Jan 2024 00:00:00 +0000\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n"
                + "\r\n"
                + body + "\r\n";
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
