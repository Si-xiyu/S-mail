package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 内存版 SMail Server HTTP 契约替身，用于 Core 侧单元和集成测试。
 *
 * <p>只实现 Core 用到的 {@code /internal/v1/native/**} 路径；行为与
 * {@code docs/design/native-mail-core-contract.md} 对齐，包括 410、409、删除重试和
 * Idempotency-Key。
 */
public class NativeServerStub implements AutoCloseable {
    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final String token;
    private final Map<String, Mailbox> mailboxes = new LinkedHashMap<>();
    private final Map<String, String> activeByAddress = new LinkedHashMap<>();
    private final Map<String, List<Message>> messages = new LinkedHashMap<>();
    private final Map<String, Submission> submissions = new LinkedHashMap<>();
    private final Map<String, String> idempotency = new LinkedHashMap<>();
    private final Map<String, Integer> generations = new LinkedHashMap<>();
    private final AtomicInteger generation = new AtomicInteger();
    private final AtomicInteger deleteFailures = new AtomicInteger();
    private final AtomicInteger createFailures = new AtomicInteger();
    private final AtomicInteger createFailuresAfterCreating = new AtomicInteger();
    private final AtomicInteger submitFailuresAfterCreating = new AtomicInteger();
    private final AtomicInteger deliverOnSubmit = new AtomicInteger();
    private volatile boolean failEveryDelete;
    private volatile boolean failEveryCreate;
    private volatile boolean failEverySubmit;
    private volatile Integer createStatusOverride;
    private volatile boolean emptyCreateBody;
    private volatile String lastIdempotencyKey;
    private volatile String lastConfirmAddress;
    private volatile JsonNode lastSubmitRequest;
    private volatile Runnable beforeSubmitResponse;

    public NativeServerStub() {
        this("test-server-token");
    }

    public NativeServerStub(String token) {
        this.token = token;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/v1/native/", this::route);
            server.start();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String token() {
        return token;
    }

    public String mailboxIdByAddress(String address) {
        return activeByAddress.get(address.toLowerCase(java.util.Locale.ROOT));
    }

    public Mailbox addMailbox(String address, String displayName) {
        String id = UUID.randomUUID().toString();
        int generationNumber = generations.merge(address, 1, Integer::sum);
        generation.incrementAndGet();
        var mailbox = new Mailbox(id, address, address.substring(0, address.indexOf('@')),
                displayName, "ACTIVE", generationNumber, Instant.now().toString(), null);
        mailboxes.put(id, mailbox);
        activeByAddress.put(address, id);
        messages.put(id, new ArrayList<>());
        return mailbox;
    }

    public Message addMessage(String mailboxId, String from, String subject, String raw,
                              Map<String, byte[]> attachments) {
        var message = new Message(UUID.randomUUID().toString(), from, subject, Instant.now().toString(),
                raw.getBytes(StandardCharsets.UTF_8), attachments);
        messages.get(mailboxId).add(message);
        return message;
    }

    public Submission submission(String id) {
        return submissions.get(id);
    }

    public void deliver(String submissionId) {
        Submission current = submissions.get(submissionId);
        if (current == null) return;
        submissions.put(submissionId, current.withStatus("DELIVERED"));
    }

    public void failNextDeletes(int count) {
        deleteFailures.set(count);
    }

    public void failEveryDelete(boolean value) {
        failEveryDelete = value;
    }

    public void failNextCreates(int count) {
        createFailures.set(count);
    }

    /** 先真实创建邮箱，再返回 503，模拟“Server 已创建但响应丢失”。 */
    public void failNextCreatesAfterCreating(int count) {
        createFailuresAfterCreating.set(count);
    }

    /** 先真实创建 submission，再返回 503，模拟“Server 已接收但响应丢失”。 */
    public void failNextSubmitsAfterCreating(int count) {
        submitFailuresAfterCreating.set(count);
    }

    /** 提交响应直接返回终态 DELIVERED，模拟“Server 在响应里就给出终态”。 */
    public void deliverNextSubmits(int count) {
        deliverOnSubmit.set(count);
    }

    public int submissionCount(String mailboxId) {
        return (int) submissions.values().stream().filter(item -> mailboxId.equals(item.mailboxId())).count();
    }

    public void failEveryCreate(boolean value) {
        failEveryCreate = value;
    }

    public void failEverySubmit(boolean value) {
        failEverySubmit = value;
    }

    public void forceCreateStatus(Integer status) {
        createStatusOverride = status;
    }

    public void forceEmptyCreateBody(boolean value) {
        emptyCreateBody = value;
    }

    public String lastIdempotencyKey() {
        return lastIdempotencyKey;
    }

    public String lastConfirmAddress() {
        return lastConfirmAddress;
    }

    public JsonNode lastSubmitRequest() {
        return lastSubmitRequest;
    }

    /** 在 Server 接受 submission、返回响应前执行一次，用于模拟 Core 落地前的并发状态变化。 */
    public void beforeSubmitResponse(Runnable action) {
        this.beforeSubmitResponse = action;
    }

    /** 模拟 Server 进入 DELETING，后续读取返回 409 MAILBOX_DELETING。 */
    public void markDeleting(String mailboxId) {
        Mailbox mailbox = mailboxes.get(mailboxId);
        if (mailbox == null || "DELETED".equals(mailbox.status())) return;
        mailboxes.put(mailboxId, new Mailbox(mailbox.id(), mailbox.address(), mailbox.localPart(),
                mailbox.displayName(), "DELETING", mailbox.generation(), mailbox.createdAt(), mailbox.deletedAt()));
    }

    public int messageCount(String mailboxId) {
        return messages.getOrDefault(mailboxId, List.of()).size();
    }

    public boolean deleted(String mailboxId) {
        Mailbox mailbox = mailboxes.get(mailboxId);
        return mailbox != null && "DELETED".equals(mailbox.status());
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ------------------------------------------------------------------ routing

    private void route(HttpExchange exchange) throws IOException {
        try {
            if (!token.equals(exchange.getRequestHeaders().getFirst(NativeServerClient.TOKEN_HEADER))) {
                error(exchange, 401, "UNAUTHORIZED", "invalid server token");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/internal/v1/native/mailboxes")) {
                if ("POST".equals(method)) create(exchange);
                else if ("GET".equals(method)) byAddress(exchange);
                else error(exchange, 405, "METHOD_NOT_ALLOWED", "method not allowed");
                return;
            }
            String rest = path.substring("/internal/v1/native/mailboxes/".length());
            String[] parts = rest.split("/");
            String mailboxId = parts[0];
            if (parts.length == 1) {
                if ("GET".equals(method)) getMailbox(exchange, mailboxId);
                else if ("DELETE".equals(method)) deleteMailbox(exchange, mailboxId);
                else error(exchange, 405, "METHOD_NOT_ALLOWED", "method not allowed");
            } else if (parts.length >= 2 && "messages".equals(parts[1])) {
                if (parts.length == 2) {
                    if ("GET".equals(method)) listMessages(exchange, mailboxId);
                    else if ("POST".equals(method)) submit(exchange, mailboxId);
                    else error(exchange, 405, "METHOD_NOT_ALLOWED", "method not allowed");
                } else if (parts.length == 3) {
                    detail(exchange, mailboxId, parts[2]);
                } else if (parts.length == 4 && "raw".equals(parts[3])) {
                    raw(exchange, mailboxId, parts[2]);
                } else if (parts.length == 5 && "attachments".equals(parts[3])) {
                    attachment(exchange, mailboxId, parts[2], parts[4]);
                } else {
                    error(exchange, 404, "NOT_FOUND", "not found");
                }
            } else if (parts.length >= 2 && "submissions".equals(parts[1])) {
                if (parts.length == 2) listSubmissions(exchange, mailboxId);
                else getSubmission(exchange, mailboxId, parts[2]);
            } else {
                error(exchange, 404, "NOT_FOUND", "not found");
            }
        } catch (RuntimeException ex) {
            error(exchange, 500, "INTERNAL_ERROR", ex.getMessage());
        }
    }

    private void create(HttpExchange exchange) throws IOException {
        JsonNode body = json.readTree(exchange.getRequestBody());
        if (failEveryCreate || createFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
            error(exchange, 503, "UNAVAILABLE", "create unavailable");
            return;
        }
        String localPart = body.path("localPart").asText("").trim().toLowerCase();
        String address = localPart + "@smail.test";
        if (activeByAddress.containsKey(address)) {
            error(exchange, 409, "ADDRESS_IN_USE", "address already has an active mailbox");
            return;
        }
        Mailbox created = addMailbox(address, body.path("displayName").asText(null));
        if (createFailuresAfterCreating.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
            error(exchange, 503, "UNAVAILABLE", "create response lost");
            return;
        }
        if (emptyCreateBody) {
            exchange.sendResponseHeaders(201, -1);
            exchange.close();
            return;
        }
        if (createStatusOverride != null) {
            respond(exchange, createStatusOverride, created);
            return;
        }
        respond(exchange, 201, created);
    }

    private void byAddress(HttpExchange exchange) throws IOException {
        String address = query(exchange, "address");
        String id = activeByAddress.get(address == null ? "" : address.toLowerCase());
        if (id == null) {
            error(exchange, 404, "MAILBOX_NOT_FOUND", "mailbox not found");
            return;
        }
        respond(exchange, 200, mailboxes.get(id));
    }

    private void getMailbox(HttpExchange exchange, String mailboxId) throws IOException {
        Mailbox mailbox = mailboxes.get(mailboxId);
        if (mailbox == null) {
            error(exchange, 404, "MAILBOX_NOT_FOUND", "mailbox not found");
            return;
        }
        if ("DELETED".equals(mailbox.status())) {
            var details = Map.<String, Object>of("mailboxId", mailbox.id(), "address", mailbox.address(),
                    "deletedAt", mailbox.deletedAt());
            error(exchange, 410, "MAILBOX_DELETED", "mailbox has been permanently deleted", details);
            return;
        }
        if ("DELETING".equals(mailbox.status())) {
            error(exchange, 409, "MAILBOX_DELETING", "deletion in progress, retry");
            return;
        }
        respond(exchange, 200, mailbox);
    }

    private void deleteMailbox(HttpExchange exchange, String mailboxId) throws IOException {
        JsonNode body = json.readTree(exchange.getRequestBody());
        String confirm = body.path("confirmAddress").asText("");
        lastConfirmAddress = confirm;
        Mailbox mailbox = mailboxes.get(mailboxId);
        if (mailbox == null) {
            error(exchange, 404, "MAILBOX_NOT_FOUND", "mailbox not found");
            return;
        }
        if (!mailbox.address().equalsIgnoreCase(confirm.trim())) {
            error(exchange, 400, "ADDRESS_MISMATCH", "confirmation address does not match");
            return;
        }
        if ("DELETED".equals(mailbox.status())) {
            respond(exchange, 200, new DeleteResult(mailbox.id(), mailbox.address(), "DELETED", true, mailbox.deletedAt()));
            return;
        }
        if (failEveryDelete || deleteFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
            error(exchange, 503, "DELETE_RETRY_REQUIRED", "deletion incomplete, retry");
            return;
        }
        activeByAddress.remove(mailbox.address());
        Mailbox deleted = new Mailbox(mailbox.id(), mailbox.address(), mailbox.localPart(),
                mailbox.displayName(), "DELETED", mailbox.generation(), mailbox.createdAt(),
                Instant.now().toString());
        mailboxes.put(mailbox.id(), deleted);
        messages.getOrDefault(mailbox.id(), List.of()).clear();
        respond(exchange, 200, new DeleteResult(deleted.id(), deleted.address(), "DELETED", false, deleted.deletedAt()));
    }

    private void listMessages(HttpExchange exchange, String mailboxId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        List<Message> all = messages.getOrDefault(mailboxId, List.of());
        int limit = intQuery(exchange, "limit", 50);
        int offset = intQuery(exchange, "offset", 0);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Message message : all.stream().skip(offset).limit(limit).toList()) {
            items.add(summary(message));
        }
        respond(exchange, 200, Map.of("items", items, "total", all.size(), "limit", limit, "offset", offset));
    }

    private void detail(HttpExchange exchange, String mailboxId, String messageId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        Message message = find(mailboxId, messageId);
        if (message == null) {
            error(exchange, 404, "MESSAGE_NOT_FOUND", "message not found");
            return;
        }
        var detail = new LinkedHashMap<String, Object>();
        detail.put("id", message.id);
        detail.put("mailboxId", mailboxId);
        detail.put("rfcMessageId", "<" + message.id + "@smail.test>");
        detail.put("from", Map.of("address", message.from, "name", ""));
        detail.put("to", List.of(Map.of("address", mailboxes.get(mailboxId).address(), "name", "")));
        detail.put("cc", List.of());
        detail.put("subject", message.subject);
        detail.put("receivedAt", message.receivedAt);
        detail.put("sizeBytes", message.raw.length);
        detail.put("text", "stub body");
        detail.put("html", "<p>stub body</p>");
        detail.put("attachments", message.attachments.entrySet().stream().map(entry -> Map.<String, Object>of(
                "id", entry.getKey(), "filename", entry.getKey(), "contentType", "application/octet-stream",
                "sizeBytes", entry.getValue().length, "inline", false)).toList());
        respond(exchange, 200, detail);
    }

    private void raw(HttpExchange exchange, String mailboxId, String messageId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        Message message = find(mailboxId, messageId);
        if (message == null) {
            error(exchange, 404, "MESSAGE_NOT_FOUND", "message not found");
            return;
        }
        byte[] bytes = message.raw;
        exchange.getResponseHeaders().set("Content-Type", "message/rfc822");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void attachment(HttpExchange exchange, String mailboxId, String messageId,
                            String attachmentId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        Message message = find(mailboxId, messageId);
        byte[] bytes = message == null ? null : message.attachments.get(attachmentId);
        if (bytes == null) {
            error(exchange, 404, "MESSAGE_NOT_FOUND", "attachment not found");
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void submit(HttpExchange exchange, String mailboxId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        if (failEverySubmit) {
            error(exchange, 503, "UNAVAILABLE", "submit unavailable");
            return;
        }
        JsonNode body = json.readTree(exchange.getRequestBody());
        lastSubmitRequest = body;
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        lastIdempotencyKey = key;
        String idempotencyIndex = mailboxId + "|" + key;
        if (key != null && idempotency.containsKey(idempotencyIndex)) {
            respond(exchange, 202, submissions.get(idempotency.get(idempotencyIndex)));
            return;
        }
        String id = UUID.randomUUID().toString();
        List<String> recipients = new ArrayList<>();
        body.path("to").forEach(node -> recipients.add(node.asText()));
        var results = recipients.stream()
                .map(address -> Map.<String, Object>of("address", address, "status", "PENDING", "lastError", ""))
                .toList();
        var submission = new Submission(id, mailboxId, "QUEUED", recipients, results, 0, null,
                "<" + UUID.randomUUID() + "@smail.test>", Instant.now().toString(),
                Instant.now().toString(), null);
        if (deliverOnSubmit.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
            submission = submission.withStatus("DELIVERED");
        }
        submissions.put(id, submission);
        if (key != null) idempotency.put(idempotencyIndex, id);
        Runnable hook = beforeSubmitResponse;
        if (hook != null) hook.run();
        if (submitFailuresAfterCreating.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
            error(exchange, 503, "UNAVAILABLE", "submit response lost");
            return;
        }
        respond(exchange, 202, submission);
    }

    private void getSubmission(HttpExchange exchange, String mailboxId, String submissionId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        Submission submission = submissions.get(submissionId);
        if (submission == null || !mailboxId.equals(submission.mailboxId())) {
            error(exchange, 404, "SUBMISSION_NOT_FOUND", "submission not found");
            return;
        }
        respond(exchange, 200, submission);
    }

    private void listSubmissions(HttpExchange exchange, String mailboxId) throws IOException {
        if (requireActive(exchange, mailboxId) == null) return;
        List<Submission> items = submissions.values().stream()
                .filter(item -> mailboxId.equals(item.mailboxId())).toList();
        respond(exchange, 200, Map.of("items", items, "limit", 50, "offset", 0));
    }

    /** 已删除或不存在邮箱统一返回错误并返回 null；活动邮箱返回自身。 */
    private Mailbox requireActive(HttpExchange exchange, String mailboxId) throws IOException {
        Mailbox mailbox = mailboxes.get(mailboxId);
        if (mailbox == null) {
            error(exchange, 404, "MAILBOX_NOT_FOUND", "mailbox not found");
            return null;
        }
        if ("DELETED".equals(mailbox.status())) {
            error(exchange, 410, "MAILBOX_DELETED", "mailbox has been permanently deleted");
            return null;
        }
        if ("DELETING".equals(mailbox.status())) {
            error(exchange, 409, "MAILBOX_DELETING", "deletion in progress, retry");
            return null;
        }
        return mailbox;
    }

    private Message find(String mailboxId, String messageId) {
        return messages.getOrDefault(mailboxId, List.of()).stream()
                .filter(message -> message.id.equals(messageId)).findFirst().orElse(null);
    }

    private Map<String, Object> summary(Message message) {
        return Map.of("id", message.id,
                "from", Map.of("address", message.from, "name", ""),
                "to", List.of(), "subject", message.subject, "receivedAt", message.receivedAt,
                "sizeBytes", message.raw.length, "hasAttachment", !message.attachments.isEmpty(),
                "preview", "stub preview");
    }

    private String query(HttpExchange exchange, String name) {
        String value = exchange.getRequestURI().getQuery();
        if (value == null) return null;
        for (String part : value.split("&")) {
            String[] pair = part.split("=", 2);
            if (pair[0].equals(name)) {
                return pair.length == 2 ? java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "";
            }
        }
        return null;
    }

    private int intQuery(HttpExchange exchange, String name, int fallback) {
        String value = query(exchange, name);
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private void respond(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = json.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        error(exchange, status, code, message, Map.of());
    }

    private void error(HttpExchange exchange, int status, String code, String message,
                       Map<String, Object> details) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        body.putAll(details);
        respond(exchange, status, body);
    }

    // ------------------------------------------------------------------ state records

    public record Mailbox(String id, String address, String localPart, String displayName,
                          String status, int generation, String createdAt, String deletedAt) {
    }

    public record DeleteResult(String id, String address, String status, boolean alreadyDeleted,
                               String deletedAt) {
    }

    public record Message(String id, String from, String subject, String receivedAt, byte[] raw,
                          Map<String, byte[]> attachments) {
    }

    public record Submission(String submissionId, String mailboxId, String status, List<String> recipients,
                             List<Map<String, Object>> recipientResults, int attempts, String lastError,
                             String rfcMessageId, String submittedAt, String updatedAt, String deliveredAt) {
        Submission withStatus(String value) {
            return new Submission(submissionId, mailboxId, value, recipients, recipientResults, attempts,
                    lastError, rfcMessageId, submittedAt, Instant.now().toString(),
                    "DELIVERED".equals(value) ? Instant.now().toString() : deliveredAt);
        }
    }
}
