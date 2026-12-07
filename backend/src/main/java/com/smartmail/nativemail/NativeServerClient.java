package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/**
 * SMail Core 对 SMail Server 内部 HTTP 契约的唯一客户端。
 *
 * <p>只访问 {@code /internal/v1/native/**}，带 {@code X-SMail-Server-Token}。所有错误转换为
 * {@link NativeServerException}，由生命周期服务决定重试还是失败关闭。
 */
@Component
public class NativeServerClient {
    static final String TOKEN_HEADER = "X-SMail-Server-Token";

    private final NativeServerProperties properties;
    private final ObjectMapper mapper;
    private final RestClient http;

    public NativeServerClient(NativeServerProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(properties.getConnectTimeoutMs(), 100))).build());
        factory.setReadTimeout(Duration.ofMillis(Math.max(properties.getReadTimeoutMs(), 100)));
        String base = properties.endpoint().isBlank() ? "http://127.0.0.1:1" : properties.endpoint();
        this.http = RestClient.builder().baseUrl(base).requestFactory(factory).build();
    }

    public void requireConfigured() {
        if (!properties.isConfigured()) {
            throw new NativeServerException(503, "NATIVE_NOT_CONFIGURED",
                    "原生邮箱服务尚未配置", false);
        }
    }

    // ------------------------------------------------------------------ mailbox

    public Mailbox createMailbox(String localPart, String displayName) {
        requireConfigured();
        return execute(() -> http.post().uri("/internal/v1/native/mailboxes")
                .header(TOKEN_HEADER, properties.getToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMailboxRequest(localPart, displayName))
                .retrieve().body(Mailbox.class));
    }

    /** 按地址查询活动邮箱；不存在返回 null。 */
    public Mailbox findMailboxByAddress(String address) {
        requireConfigured();
        try {
            return execute(() -> http.get()
                    .uri(builder -> builder.path("/internal/v1/native/mailboxes")
                            .queryParam("address", address).build())
                    .header(TOKEN_HEADER, properties.getToken())
                    .retrieve().body(Mailbox.class));
        } catch (NativeServerException ex) {
            if (ex.hasStatus(404)) return null;
            throw ex;
        }
    }

    public Mailbox getMailbox(String serverMailboxId) {
        requireConfigured();
        return execute(() -> http.get().uri("/internal/v1/native/mailboxes/{id}", serverMailboxId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(Mailbox.class));
    }

    public DeleteMailboxResult deleteMailbox(String serverMailboxId, String confirmAddress) {
        requireConfigured();
        return execute(() -> http.method(HttpMethod.DELETE)
                .uri("/internal/v1/native/mailboxes/{id}", serverMailboxId)
                .header(TOKEN_HEADER, properties.getToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DeleteMailboxRequest(confirmAddress))
                .retrieve().body(DeleteMailboxResult.class));
    }

    // ------------------------------------------------------------------ messages

    public MessagePage listMessages(String serverMailboxId, int limit, int offset) {
        requireConfigured();
        return execute(() -> http.get()
                .uri(builder -> builder.path("/internal/v1/native/mailboxes/{id}/messages")
                        .queryParam("limit", limit).queryParam("offset", offset).build(serverMailboxId))
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(MessagePage.class));
    }

    public MessageDetail getMessage(String serverMailboxId, String messageId) {
        requireConfigured();
        return execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/messages/{message}", serverMailboxId, messageId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(MessageDetail.class));
    }

    public byte[] downloadRaw(String serverMailboxId, String messageId) {
        requireConfigured();
        return execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/messages/{message}/raw", serverMailboxId, messageId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(byte[].class));
    }

    public byte[] downloadAttachment(String serverMailboxId, String messageId, String attachmentId) {
        requireConfigured();
        return execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/messages/{message}/attachments/{attachment}",
                        serverMailboxId, messageId, attachmentId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(byte[].class));
    }

    // ------------------------------------------------------------------ submissions

    public Submission submit(String serverMailboxId, SubmitRequest request, String idempotencyKey) {
        requireConfigured();
        return execute(() -> {
            var spec = http.post().uri("/internal/v1/native/mailboxes/{id}/messages", serverMailboxId)
                    .header(TOKEN_HEADER, properties.getToken())
                    .contentType(MediaType.APPLICATION_JSON);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                spec = spec.header("Idempotency-Key", idempotencyKey);
            }
            return spec.body(request).retrieve().body(Submission.class);
        });
    }

    public Submission getSubmission(String serverMailboxId, String submissionId) {
        requireConfigured();
        return execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/submissions/{submission}",
                        serverMailboxId, submissionId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(Submission.class));
    }

    public SubmissionPage listSubmissions(String serverMailboxId, int limit, int offset) {
        requireConfigured();
        return execute(() -> http.get()
                .uri(builder -> builder.path("/internal/v1/native/mailboxes/{id}/submissions")
                        .queryParam("limit", limit).queryParam("offset", offset).build(serverMailboxId))
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().body(SubmissionPage.class));
    }

    // ------------------------------------------------------------------ plumbing

    private <T> T execute(Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientResponseException ex) {
            throw translate(ex);
        } catch (ResourceAccessException ex) {
            throw new NativeServerException(0, "SERVER_UNAVAILABLE",
                    "无法连接原生邮箱服务: " + ex.getMessage(), true, ex);
        }
    }

    private NativeServerException translate(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        String code = "HTTP_" + status;
        String message = ex.getStatusText();
        try {
            JsonNode body = mapper.readTree(ex.getResponseBodyAsString());
            if (body != null) {
                if (body.hasNonNull("code")) code = body.get("code").asText();
                if (body.hasNonNull("message")) message = body.get("message").asText();
            }
        } catch (Exception ignored) {
            // 非 JSON 错误体保留 HTTP 状态说明。
        }
        boolean retryable = status >= 500 || status == 408 || status == 429;
        return new NativeServerException(status, code, message, retryable, ex);
    }

    // ------------------------------------------------------------------ DTOs

    public record CreateMailboxRequest(String localPart, String displayName) {
    }

    public record DeleteMailboxRequest(String confirmAddress) {
    }

    public record Mailbox(String id, String address, String localPart, String displayName,
                          String status, int generation, String createdAt, String deletedAt) {
    }

    public record Address(String address, String name) {
    }

    public record MessageSummary(String id, Address from, List<Address> to, String subject,
                                 String receivedAt, long sizeBytes, boolean hasAttachment, String preview) {
    }

    public record MessagePage(List<MessageSummary> items, long total, int limit, int offset) {
    }

    public record AttachmentInfo(String id, String filename, String contentType, long sizeBytes, boolean inline) {
    }

    public record MessageDetail(String id, String mailboxId, String rfcMessageId, Address from,
                                List<Address> to, List<Address> cc, String subject, String receivedAt,
                                long sizeBytes, String text, String html, List<AttachmentInfo> attachments) {
    }

    public record DeleteMailboxResult(String id, String address, String status, boolean alreadyDeleted,
                                      String deletedAt) {
    }

    public record SubmitAttachment(String filename, String contentType, String contentBase64) {
    }

    public record SubmitRequest(List<String> to, List<String> cc, List<String> bcc, String subject,
                                String text, String html, List<SubmitAttachment> attachments,
                                String inReplyTo, List<String> references) {
    }

    public record RecipientResult(String address, String status, String lastError) {
    }

    public record Submission(String submissionId, String mailboxId, String status, List<String> recipients,
                             List<RecipientResult> recipientResults, int attempts, String lastError,
                             String rfcMessageId, String submittedAt, String updatedAt, String deliveredAt) {
    }

    public record SubmissionPage(List<Submission> items, int limit, int offset) {
    }
}
