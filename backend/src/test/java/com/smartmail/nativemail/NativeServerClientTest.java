package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeServerClientTest {
    private NativeServerStub stub;
    private NativeServerClient client;

    @BeforeEach
    void setUp() {
        stub = new NativeServerStub();
        var properties = new NativeServerProperties();
        properties.setBaseUrl(stub.baseUrl());
        properties.setToken(stub.token());
        properties.setDomain("smail.test");
        properties.setConnectTimeoutMs(1000);
        properties.setReadTimeoutMs(3000);
        client = new NativeServerClient(properties, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        stub.close();
    }

    @Test
    void createsQueriesAndDeletesMailboxWithConfirmAddress() {
        var created = client.createMailbox("review", "Review Agent");
        assertThat(created.id()).isNotBlank();
        assertThat(created.address()).isEqualTo("review@smail.test");
        assertThat(created.status()).isEqualTo("ACTIVE");

        assertThat(client.findMailboxByAddress("review@smail.test").id()).isEqualTo(created.id());
        assertThat(client.findMailboxByAddress("absent@smail.test")).isNull();

        var mismatch = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> client.deleteMailbox(created.id(), "other@smail.test"), NativeServerException.class);
        assertThat(mismatch.getCode()).isEqualTo("ADDRESS_MISMATCH");
        assertThat(mismatch.getStatus()).isEqualTo(400);
        assertThat(mismatch.isRetryable()).isFalse();
        assertThat(stub.deleted(created.id())).isFalse();

        var deleted = client.deleteMailbox(created.id(), "Review@SMail.test");
        assertThat(deleted.status()).isEqualTo("DELETED");
        assertThat(deleted.alreadyDeleted()).isFalse();
        assertThat(stub.deleted(created.id())).isTrue();

        var gone = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> client.getMailbox(created.id()), NativeServerException.class);
        assertThat(gone.getStatus()).isEqualTo(410);
        assertThat(gone.getCode()).isEqualTo("MAILBOX_DELETED");
        assertThat(gone.isRetryable()).isFalse();

        assertThat(client.deleteMailbox(created.id(), created.address()).alreadyDeleted()).isTrue();
    }

    @Test
    void readsMessagesRawAndAttachments() {
        var mailbox = stub.addMailbox("review@smail.test", "Review");
        String raw = "From: alice@gmail.com\r\nSubject: Hello\r\n\r\nBody";
        var message = stub.addMessage(mailbox.id(), "alice@gmail.com", "Hello", raw,
                Map.of("att-1", "attachment-bytes".getBytes(StandardCharsets.UTF_8)));

        var page = client.listMessages(mailbox.id(), 50, 0);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items().get(0).id()).isEqualTo(message.id());
        assertThat(page.items().get(0).hasAttachment()).isTrue();

        var detail = client.getMessage(mailbox.id(), message.id());
        assertThat(detail.subject()).isEqualTo("Hello");
        assertThat(detail.attachments()).hasSize(1);

        assertThat(new String(client.downloadRaw(mailbox.id(), message.id()), StandardCharsets.UTF_8))
                .isEqualTo(raw);
        assertThat(new String(client.downloadAttachment(mailbox.id(), message.id(), "att-1"),
                StandardCharsets.UTF_8)).isEqualTo("attachment-bytes");
    }

    @Test
    void submitsWithIdempotencyKeyAndReadsDeliveryStatus() {
        var mailbox = stub.addMailbox("review@smail.test", "Review");
        var request = new NativeServerClient.SubmitRequest(List.of("bob@gmail.com"), List.of("cc@gmail.com"),
                List.of("bcc@gmail.com"), "Hi", "Hello", "<p>Hello</p>",
                List.of(new NativeServerClient.SubmitAttachment("note.txt", "text/plain",
                        java.util.Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8)))),
                "<parent@example.net>", List.of("<parent@example.net>"));

        var submitted = client.submit(mailbox.id(), request, "key-1");
        assertThat(submitted.status()).isEqualTo("QUEUED");
        assertThat(stub.lastIdempotencyKey()).isEqualTo("key-1");
        assertThat(submitted.recipients()).containsExactly("bob@gmail.com");
        assertThat(stub.lastSubmitRequest().path("subject").asText()).isEqualTo("Hi");
        assertThat(stub.lastSubmitRequest().path("text").asText()).isEqualTo("Hello");
        assertThat(stub.lastSubmitRequest().path("html").asText()).isEqualTo("<p>Hello</p>");
        assertThat(stub.lastSubmitRequest().path("to").get(0).asText()).isEqualTo("bob@gmail.com");
        assertThat(stub.lastSubmitRequest().path("cc").get(0).asText()).isEqualTo("cc@gmail.com");
        assertThat(stub.lastSubmitRequest().path("bcc").get(0).asText()).isEqualTo("bcc@gmail.com");
        assertThat(stub.lastSubmitRequest().path("inReplyTo").asText()).isEqualTo("<parent@example.net>");
        assertThat(stub.lastSubmitRequest().path("references").get(0).asText()).isEqualTo("<parent@example.net>");
        assertThat(stub.lastSubmitRequest().path("attachments").get(0).path("filename").asText())
                .isEqualTo("note.txt");
        assertThat(stub.lastSubmitRequest().path("attachments").get(0).path("contentBase64").asText())
                .isEqualTo(java.util.Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8)));

        var duplicate = client.submit(mailbox.id(), request, "key-1");
        assertThat(duplicate.submissionId()).isEqualTo(submitted.submissionId());

        assertThat(client.getSubmission(mailbox.id(), submitted.submissionId()).status()).isEqualTo("QUEUED");
        stub.deliver(submitted.submissionId());
        assertThat(client.getSubmission(mailbox.id(), submitted.submissionId()).status()).isEqualTo("DELIVERED");
        assertThat(client.listSubmissions(mailbox.id(), 50, 0).items()).hasSize(1);
    }

    @Test
    void mailboxDeletingConflictIsRetryableButAddressInUseIsNot() {
        var mailbox = stub.addMailbox("deleting@smail.test", null);
        stub.markDeleting(mailbox.id());
        assertThatThrownBy(() -> client.getMailbox(mailbox.id()))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(409);
                    assertThat(ex.getCode()).isEqualTo("MAILBOX_DELETING");
                    assertThat(ex.isRetryable()).isTrue();
                });

        var inUse = stub.addMailbox("taken@smail.test", null);
        assertThat(inUse).isNotNull();
        assertThatThrownBy(() -> client.createMailbox("taken", null))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(409);
                    assertThat(ex.getCode()).isEqualTo("ADDRESS_IN_USE");
                    assertThat(ex.isRetryable()).isFalse();
                });
    }

    @Test
    void translatesServerErrorsAndConnectionFailures() {
        var unauthorized = new NativeServerProperties();
        unauthorized.setBaseUrl(stub.baseUrl());
        unauthorized.setToken("wrong");
        unauthorized.setDomain("smail.test");
        var rejected = new NativeServerClient(unauthorized, new ObjectMapper());
        assertThatThrownBy(() -> rejected.createMailbox("review", null))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(401);
                    assertThat(ex.getCode()).isEqualTo("UNAUTHORIZED");
                    assertThat(ex.isRetryable()).isFalse();
                });

        stub.failNextDeletes(1);
        var mailbox = stub.addMailbox("retry@smail.test", null);
        assertThatThrownBy(() -> client.deleteMailbox(mailbox.id(), mailbox.address()))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(503);
                    assertThat(ex.getCode()).isEqualTo("DELETE_RETRY_REQUIRED");
                    assertThat(ex.isRetryable()).isTrue();
                });
        assertThat(client.deleteMailbox(mailbox.id(), mailbox.address()).status()).isEqualTo("DELETED");

        stub.close();
        assertThatThrownBy(() -> client.listMessages(mailbox.id(), 10, 0))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getStatus()).isZero();
                    assertThat(ex.getCode()).isEqualTo("SERVER_UNAVAILABLE");
                    assertThat(ex.isRetryable()).isTrue();
                });
    }

    @Test
    void rejectsWrongSuccessStatusOrEmptyBodyAsProtocolError() {
        stub.forceCreateStatus(200);
        assertThatThrownBy(() -> client.createMailbox("protocol", null))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getStatus()).isZero();
                    assertThat(ex.getCode()).isEqualTo("SERVER_PROTOCOL_ERROR");
                    assertThat(ex.isRetryable()).isFalse();
                });
        stub.forceCreateStatus(null);
        stub.forceEmptyCreateBody(true);
        assertThatThrownBy(() -> client.createMailbox("protocol-empty", null))
                .isInstanceOfSatisfying(NativeServerException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo("SERVER_PROTOCOL_ERROR"));
    }

    @Test
    void refusesToCallServerWhenConfigurationIsMissing() {
        var properties = new NativeServerProperties();
        var unconfigured = new NativeServerClient(properties, new ObjectMapper());
        assertThatThrownBy(() -> unconfigured.createMailbox("review", null))
                .isInstanceOfSatisfying(NativeServerException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("NATIVE_NOT_CONFIGURED");
                    assertThat(ex.isRetryable()).isFalse();
                });
    }
}
