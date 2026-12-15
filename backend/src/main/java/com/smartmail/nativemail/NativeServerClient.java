package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * SMail Core 对 SMail Server 内部 HTTP 契约的唯一客户端。
 *
 * <p>只访问 {@code /internal/v1/native/**}，带 {@code X-SMail-Server-Token}。所有错误转换为
 * {@link NativeServerException}，由生命周期服务决定重试还是失败关闭。客户端显式校验契约要求的
 * 201/202/200 状态和响应体，避免反向代理返回 200 时被静默接受。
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
        var entity = execute(() -> http.post().uri("/internal/v1/native/mailboxes")
                .header(TOKEN_HEADER, properties.getToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMailboxRequest(localPart, displayName))
                .retrieve().toEntity(Mailbox.class));
        return require(entity, 201, "创建邮箱");
    }

    /** 按地址查询活动邮箱；不存在返回 null。 */
    public Mailbox findMailboxByAddress(String address) {
        requireConfigured();
        try {
            var entity = execute(() -> http.get()
                    .uri(builder -> builder.path("/internal/v1/native/mailboxes")
                            .queryParam("address", address).build())
                    .header(TOKEN_HEADER, properties.getToken())
                    .retrieve().toEntity(Mailbox.class));
            return require(entity, 200, "按地址查询邮箱");
        } catch (NativeServerException ex) {
            if (ex.hasStatus(404) && "MAILBOX_NOT_FOUND".equals(ex.getCode())) return null;
            throw ex;
        }
    }

    public Mailbox getMailbox(String serverMailboxId) {
        requireConfigured();
        var entity = execute(() -> http.get().uri("/internal/v1/native/mailboxes/{id}", serverMailboxId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(Mailbox.class));
        return require(entity, 200, "读取邮箱");
    }

    public DeleteMailboxResult deleteMailbox(String serverMailboxId, String confirmAddress) {
        requireConfigured();
        var entity = execute(() -> http.method(HttpMethod.DELETE)
                .uri("/internal/v1/native/mailboxes/{id}", serverMailboxId)
                .header(TOKEN_HEADER, properties.getToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DeleteMailboxRequest(confirmAddress))
                .retrieve().toEntity(DeleteMailboxResult.class));
        return require(entity, 200, "删除邮箱");
    }

    // ------------------------------------------------------------------ messages

    public MessagePage listMessages(String serverMailboxId, int limit, int offset) {
        requireConfigured();
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        int safeOffset = Math.max(offset, 0);
        var entity = execute(() -> http.get()
                .uri(builder -> builder.path("/internal/v1/native/mailboxes/{id}/messages")
                        .queryParam("limit", safeLimit).queryParam("offset", safeOffset).build(serverMailboxId))
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(MessagePage.class));
        return require(entity, 200, "列出邮件");
    }

    public MessageDetail getMessage(String serverMailboxId, String messageId) {
        requireConfigured();
        var entity = execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/messages/{message}", serverMailboxId, messageId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(MessageDetail.class));
        return require(entity, 200, "读取邮件");
    }

    public byte[] downloadRaw(String serverMailboxId, String messageId) {
        requireConfigured();
        var entity = execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/messages/{message}/raw", serverMailboxId, messageId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(byte[].class));
        return limit(require(entity, 200, "读取邮件原文"), "邮件原文");
    }

    public byte[] downloadAttachment(String serverMailboxId, String messageId, String attachmentId) {
        requireConfigured();
        var entity = execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/messages/{message}/attachments/{attachment}",
                        serverMailboxId, messageId, attachmentId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(byte[].class));
        return limit(require(entity, 200, "读取附件"), properties.getMaxAttachmentBytes(), "附件");
    }

    // ------------------------------------------------------------------ submissions

    public Submission submit(String serverMailboxId, SubmitRequest request, String idempotencyKey) {
        requireConfigured();
        // Server 的请求大小过滤器拒绝 chunked 提交；显式序列化并带 Content-Length。
        final byte[] body;
        try {
            body = mapper.writeValueAsBytes(request);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw protocol("提交发信：无法序列化请求体");
        }
        var entity = execute(() -> {
            var spec = http.post().uri("/internal/v1/native/mailboxes/{id}/messages", serverMailboxId)
                    .header(TOKEN_HEADER, properties.getToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .contentLength(body.length);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                spec = spec.header("Idempotency-Key", idempotencyKey);
            }
            return spec.body(body).retrieve().toEntity(Submission.class);
        });
        return require(entity, 202, "提交发信");
    }

    public Submission getSubmission(String serverMailboxId, String submissionId) {
        requireConfigured();
        var entity = execute(() -> http.get()
                .uri("/internal/v1/native/mailboxes/{id}/submissions/{submission}",
                        serverMailboxId, submissionId)
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(Submission.class));
        return require(entity, 200, "查询投递状态");
    }

    public SubmissionPage listSubmissions(String serverMailboxId, int limit, int offset) {
        requireConfigured();
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        int safeOffset = Math.max(offset, 0);
        var entity = execute(() -> http.get()
                .uri(builder -> builder.path("/internal/v1/native/mailboxes/{id}/submissions")
                        .queryParam("limit", safeLimit).queryParam("offset", safeOffset).build(serverMailboxId))
                .header(TOKEN_HEADER, properties.getToken())
                .retrieve().toEntity(SubmissionPage.class));
        return require(entity, 200, "列出投递记录");
    }

    // ------------------------------------------------------------------ plumbing

    private <T> ResponseEntity<T> execute(Supplier<ResponseEntity<T>> call) {
        try {
            return call.get();
        } catch (RestClientResponseException ex) {
            throw translate(ex);
        } catch (ResourceAccessException ex) {
            throw new NativeServerException(0, "SERVER_UNAVAILABLE",
                    "无法连接原生邮箱服务: " + ex.getMessage(), true, ex);
        } catch (RestClientException ex) {
            // 响应体转换失败、非法 URI/头等协议级问题：不可重试，交给调用方暴露为 503。
            throw new NativeServerException(0, "SERVER_PROTOCOL_ERROR",
                    "原生邮箱服务响应不符合契约: " + ex.getMessage(), false, ex);
        }
    }

    private <T> T require(ResponseEntity<T> entity, int expected, String operation) {
        if (entity == null) {
            throw protocol(operation + "：服务端未返回响应");
        }
        if (entity.getStatusCode().value() != expected) {
            throw protocol(operation + "：期望 HTTP " + expected + "，实际 " + entity.getStatusCode().value());
        }
        if (entity.getBody() == null) {
            throw protocol(operation + "：服务端返回空响应体");
        }
        return entity.getBody();
    }

    private byte[] limit(byte[] body, String what) {
        return limit(body, properties.getMaxRawBytes(), what);
    }

    private byte[] limit(byte[] body, long max, String what) {
        if (body.length > max) {
            throw new NativeServerException(413, "MESSAGE_TOO_LARGE",
                    what + "超过配置上限 " + max + " 字节", false);
        }
        return body;
    }

    private NativeServerException protocol(String message) {
        return new NativeServerException(0, "SERVER_PROTOCOL_ERROR", message, false);
    }

    private NativeServerException translate(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        String code = "HTTP_" + status;
        String message = ex.getStatusText();
        Map<String, Object> details = new LinkedHashMap<>();
        try {
            JsonNode body = mapper.readTree(ex.getResponseBodyAsString());
            if (body != null) {
                if (body.hasNonNull("code")) code = body.get("code").asText();
                if (body.hasNonNull("message")) message = body.get("message").asText();
                body.fields().forEachRemaining(entry -> {
                    if (!"code".equals(entry.getKey()) && !"message".equals(entry.getKey())) {
                        details.put(entry.getKey(), entry.getValue().isValueNode()
                                ? entry.getValue().asText() : entry.getValue().toString());
                    }
                });
            }
        } catch (Exception ignored) {
            // 非 JSON 错误体保留 HTTP 状态说明。
        }
        boolean retryable = status >= 500 || status == 408 || status == 429
                || "MAILBOX_DELETING".equals(code) || "DELETE_RETRY_REQUIRED".equals(code);
        return new NativeServerException(status, code, message, retryable, details, ex);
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
