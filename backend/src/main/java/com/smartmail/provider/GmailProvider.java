package com.smartmail.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartmail.common.exception.BusinessException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
class GmailProvider implements MailProvider {
    private static final String API = "https://gmail.googleapis.com/gmail/v1/users/me";
    private static final String AUTH = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKENS = "https://oauth2.googleapis.com/token";
    private final RestClient http;
    private final String clientId;
    private final String clientSecret;
    private final String callback;

    @Autowired
    GmailProvider(@Value("${smartmail.gmail.client-id:}") String clientId,
                  @Value("${smartmail.gmail.client-secret:}") String clientSecret,
                  @Value("${smartmail.gmail.callback:}") String callback,
                  @Value("${smartmail.gmail.proxy:}") String proxyUrl) {
        this(clientId, clientSecret, callback, createHttpClient(proxyUrl));
    }

    GmailProvider(String clientId, String clientSecret, String callback, RestClient http) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.callback = callback;
        this.http = http;
    }

    private static RestClient createHttpClient(String proxyUrl) {
        var builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10));
        resolveProxy(proxyUrl, System.getenv("HTTPS_PROXY"), System.getenv("HTTP_PROXY"))
                .ifPresent(addr -> builder.proxy(ProxySelector.of(addr)));
        var factory = new JdkClientHttpRequestFactory(builder.build());
        factory.setReadTimeout(Duration.ofSeconds(20));
        return RestClient.builder().requestFactory(factory).build();
    }

    static Optional<InetSocketAddress> resolveProxy(String explicitProxy, String httpsProxy, String httpProxy) {
        for (String candidate : new String[] { explicitProxy, httpsProxy, httpProxy }) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            String normalized = candidate.trim();
            if (!normalized.contains("://")) {
                normalized = "http://" + normalized;
            }
            try {
                URI uri = URI.create(normalized);
                if (uri.getHost() != null && !uri.getHost().isBlank() && uri.getPort() > 0) {
                    return Optional.of(new InetSocketAddress(uri.getHost(), uri.getPort()));
                }
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed proxy entry and continue fallback chain
            }
        }
        return Optional.empty();
    }

    public String type() { return "GMAIL"; }

    String authorization(String state, String challenge) {
        if (clientId.isBlank() || clientSecret.isBlank() || callback.isBlank()) {
            throw new BusinessException(400, "服务端尚未配置 Gmail OAuth");
        }
        return UriComponentsBuilder.fromUriString(AUTH)
                .queryParam("client_id", "{client}")
                .queryParam("redirect_uri", "{callback}")
                .queryParam("scope", "{scope}")
                .queryParam("response_type", "code").queryParam("access_type", "offline")
                .queryParam("prompt", "consent").queryParam("state", state)
                .queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256")
                .encode().buildAndExpand(clientId, callback, "https://www.googleapis.com/auth/gmail.modify")
                .toUriString();
    }

    Connection exchange(String code, String verifier) {
        JsonNode auth = token(Map.of("grant_type", "authorization_code", "code", code,
                "code_verifier", verifier, "redirect_uri", callback));
        String email = get(auth.path("access_token").asText(), "/profile").path("emailAddress").asText();
        String refresh = auth.path("refresh_token").asText();
        if (email.isBlank() || refresh.isBlank()) {
            throw new BusinessException(400, "Google 未返回邮箱或离线授权，请重新授权");
        }
        return new Connection(email, refresh);
    }

    void revoke(String refreshToken) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("token", refreshToken);
        http.post().uri("https://oauth2.googleapis.com/revoke").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().toBodilessEntity();
    }

    public Batch sync(Account account, Set<String> newestCachedKeys, Set<String> retryKeys) {
        String access = access(account);
        if (account.cursor() == null) return initial(access, newestCachedKeys, retryKeys);
        String[] checkpoint = account.cursor().split("\\|", 2);
        return incremental(access, checkpoint[0], checkpoint.length == 2 ? checkpoint[1] : null,
                newestCachedKeys, retryKeys);
    }

    private Batch initial(String access, Set<String> newestCachedKeys, Set<String> retryKeys) {
        // Capture the checkpoint first so mutations made while importing are included next time.
        String historyId = get(access, "/profile").path("historyId").asText();
        Set<String> ids = new LinkedHashSet<>();
        String backfill = addBackfillPage(access, null, ids);
        ids.addAll(newestCachedKeys);
        ids.addAll(retryKeys);
        return new Batch(cursor(historyId, backfill), messages(access, ids, newestCachedKeys, retryKeys));
    }

    private Batch incremental(String access, String historyId, String backfill, Set<String> newestCachedKeys,
                              Set<String> retryKeys) {
        String uri = "/history?maxResults=10&startHistoryId=" + historyId;
        JsonNode page;
        try {
            page = get(access, uri);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() != 404) throw ex;
            return initial(access, newestCachedKeys, retryKeys);
        }
        Set<String> ids = new LinkedHashSet<>();
        String lastEvent = historyId;
        for (JsonNode event : page.path("history")) {
            lastEvent = event.path("id").asText(lastEvent);
            // The typed arrays carry IDs for edits and deletions as well as new mail.
            for (String field : List.of("messagesAdded", "messagesDeleted", "labelsAdded", "labelsRemoved")) {
                event.path(field).forEach(change -> addId(ids, change.path("message")));
            }
            event.path("messages").forEach(message -> addId(ids, message));
        }
        ids.addAll(retryKeys);
        String nextHistory = page.hasNonNull("nextPageToken") ? lastEvent : page.path("historyId").asText(historyId);
        String nextBackfill = backfill == null ? null : addBackfillPage(access, backfill, ids);
        return new Batch(cursor(nextHistory, nextBackfill), messages(access, ids, newestCachedKeys, retryKeys));
    }

    private String addBackfillPage(String access, String token, Set<String> ids) {
        String path = "/messages?maxResults=10&includeSpamTrash=true";
        JsonNode page;
        try {
            page = get(access, token == null ? path : path + "&pageToken=" +
                    java.net.URLEncoder.encode(token, java.nio.charset.StandardCharsets.UTF_8));
        } catch (RestClientResponseException ex) {
            if (token == null || ex.getStatusCode().value() != 400) throw ex;
            page = get(access, path);
        }
        page.path("messages").forEach(message -> addId(ids, message));
        return page.path("nextPageToken").asText(null);
    }

    private String cursor(String historyId, String backfill) {
        if (historyId.isBlank()) throw new IllegalStateException("Gmail response has no history ID");
        return backfill == null ? historyId : historyId + "|" + backfill;
    }

    private void addId(Set<String> ids, JsonNode message) {
        String id = message.path("id").asText();
        if (!id.isBlank()) ids.add(id);
    }

    private List<Change> messages(String access, Set<String> ids, Set<String> newestCachedKeys,
                                 Set<String> retryKeys) {
        List<Change> changes = new ArrayList<>();
        for (String id : ids) {
            try {
                JsonNode row = get(access, "/messages/" + id + "?format=metadata");
                Set<String> labels = new LinkedHashSet<>();
                row.path("labelIds").forEach(label -> labels.add(label.asText()));
                String folder = labels.contains("TRASH") ? "TRASH" : labels.contains("SPAM") ? "JUNK"
                        : labels.contains("INBOX") ? "INBOX" : labels.contains("SENT") ? "SENT"
                        : labels.contains("DRAFT") ? "DRAFTS" : "ARCHIVE";
                boolean cachedAndComplete = newestCachedKeys.contains(id) && !retryKeys.contains(id);
                byte[] mime = cachedAndComplete || row.path("sizeEstimate").asLong() > 10_000_000 ? null :
                        Base64.getUrlDecoder().decode(get(access, "/messages/" + id + "?format=raw").path("raw").asText());
                changes.add(new Change(id, row.path("threadId").asText(null), folder,
                        !labels.contains("UNREAD"), labels.contains("STARRED"),
                        Instant.ofEpochMilli(row.path("internalDate").asLong()), mime, false));
            } catch (RestClientResponseException ex) {
                if (ex.getStatusCode().value() != 404) throw ex;
                changes.add(new Change(id, null, null, false, false, null, null, true));
            }
        }
        return changes;
    }

    public void updateFlags(Account account, String key, Boolean read, Boolean starred) {
        var add = new ArrayList<String>();
        var remove = new ArrayList<String>();
        if (read != null) (read ? remove : add).add("UNREAD");
        if (starred != null) (starred ? add : remove).add("STARRED");
        http.post().uri(API + "/messages/" + key + "/modify")
                .headers(headers -> headers.setBearerAuth(access(account)))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("addLabelIds", add, "removeLabelIds", remove))
                .retrieve().toBodilessEntity();
    }

    public Submission send(Account account, MimeMessage message, String threadKey) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try {
            message.writeTo(bytes);
        } catch (Exception ex) {
            throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                    "Gmail 邮件内容无法编码，邮件未提交", ex);
        }
        String accessToken;
        try {
            accessToken = access(account);
        } catch (Exception ex) {
            throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                    "Gmail 授权刷新失败，邮件未提交", ex);
        }
        var request = new LinkedHashMap<String, String>();
        request.put("raw", Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray()));
        if (threadKey != null) request.put("threadId", threadKey);
        JsonNode submitted;
        try {
            submitted = http.post().uri(API + "/messages/send")
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
        } catch (Exception ex) {
            throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                    "Gmail 提交失败或结果未知，请先检查发件箱", ex);
        }
        if (submitted == null || !submitted.hasNonNull("id")) {
            throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                    "Gmail 提交未返回消息 ID，结果未知");
        }
        return new Submission(submitted.path("id").asText(), submitted.path("threadId").asText(null));
    }

    private String access(Account account) {
        return token(Map.of("grant_type", "refresh_token", "refresh_token", account.secret()))
                .path("access_token").asText();
    }

    private JsonNode token(Map<String, String> fields) {
        var form = new LinkedMultiValueMap<String, String>();
        form.setAll(fields);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        return http.post().uri(TOKENS).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().body(JsonNode.class);
    }

    private JsonNode get(String token, String path) {
        return http.get().uri(java.net.URI.create(API + path)).headers(headers -> headers.setBearerAuth(token))
                .retrieve().body(JsonNode.class);
    }

    record Connection(String email, String refreshToken) {
        @Override
        public String toString() {
            return "Connection[email=" + email + "]";
        }
    }
}
