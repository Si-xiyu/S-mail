package com.smartmail.provider;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GmailProviderContractTest {
    private static final String API = "https://gmail.googleapis.com/gmail/v1/users/me";
    private final RestClient.Builder http = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(http).build();
    private final GmailProvider provider = new GmailProvider("client", "secret", "http://localhost/callback", http.build());

    @Test
    void startsBackfillAndContinuesAlongsideHistoryEvents() throws Exception {
        token();
        get("/profile", "{\"historyId\":\"100\"}");
        get("/messages?maxResults=10&includeSpamTrash=true",
                "{\"messages\":[{\"id\":\"first\"}],\"nextPageToken\":\"more+/\"}");
        var initialMetadata = "{\"threadId\":\"t1\",\"labelIds\":[\"INBOX\",\"UNREAD\"],\"internalDate\":\"9000\"}";
        get("/messages/first?format=metadata", initialMetadata);
        mime("first");
        var initial = provider.sync(account(null), Set.of());
        assertThat(initial.cursor()).isEqualTo("100|more+/");
        assertThat(initial.changes()).singleElement().satisfies(change -> {
            assertThat(change.folder()).isEqualTo("INBOX");
            assertThat(change.read()).isFalse();
            assertThat(change.mime()).isNotEmpty();
        });
        server.verify();
        server.reset();

        token();
        get("/history?maxResults=10&startHistoryId=100",
                """
                {"history":[{"id":"120",
                    "messagesDeleted":[{"message":{"id":"gone"}}],
                    "labelsAdded":[{"message":{"id":"first"}}]
                }],"historyId":"130"}
                """);
        get("/messages?maxResults=10&includeSpamTrash=true&pageToken=more%2B%2F",
                "{\"messages\":[{\"id\":\"older\"}]}");
        server.expect(requestTo(API + "/messages/gone?format=metadata")).andRespond(withResourceNotFound());
        get("/messages/first?format=metadata",
                "{\"threadId\":\"t1\",\"labelIds\":[\"INBOX\",\"STARRED\"],\"internalDate\":\"9000\"}");
        get("/messages/older?format=metadata",
                "{\"threadId\":\"t2\",\"labelIds\":[\"SENT\"],\"internalDate\":\"8000\"}");
        mime("older");

        var more = provider.sync(account(initial.cursor()), Set.of("first", "gone"));
        assertThat(more.cursor()).isEqualTo("130");
        assertThat(more.changes()).hasSize(3);
        assertThat(more.changes().get(0).removed()).isTrue();
        assertThat(more.changes().get(1).read()).isTrue();
        assertThat(more.changes().get(1).starred()).isTrue();
        assertThat(more.changes().get(1).mime()).isNull();
        assertThat(more.changes().get(2).folder()).isEqualTo("SENT");
        server.verify();
    }

    @Test
    void restartsFromProfileWhenHistoryIsExpiredAndReconcilesCachedKeys() throws Exception {
        token();
        server.expect(requestTo(API + "/history?maxResults=10&startHistoryId=expired")).andRespond(withResourceNotFound());
        get("/profile", "{\"historyId\":\"200\"}");
        get("/messages?maxResults=10&includeSpamTrash=true", "{}");
        server.expect(requestTo(API + "/messages/cached?format=metadata")).andRespond(withResourceNotFound());
        var fresh = provider.sync(account("expired"), Set.of("cached"));
        assertThat(fresh.cursor()).isEqualTo("200");
        assertThat(fresh.changes()).singleElement().satisfies(change -> assertThat(change.removed()).isTrue());
        server.verify();
    }

    @Test
    void classifiesTokenFailureAsNotSubmitted() {
        server.expect(requestTo(TOKENS)).andRespond(withServerError());

        assertThatThrownBy(() -> provider.send(account(null), message(), null))
                .isInstanceOf(MailSendException.class)
                .satisfies(ex -> assertThat(((MailSendException) ex).getOutcome())
                        .isEqualTo(MailSendException.Outcome.NOT_SUBMITTED));
        server.verify();
    }

    @Test
    void classifiesSendFailureAsUnknown() {
        token();
        server.expect(requestTo(API + "/messages/send")).andRespond(withServerError());

        assertThatThrownBy(() -> provider.send(account(null), message(), null))
                .isInstanceOf(MailSendException.class)
                .satisfies(ex -> assertThat(((MailSendException) ex).getOutcome())
                        .isEqualTo(MailSendException.Outcome.UNKNOWN));
        server.verify();
    }

    @Test
    void successfulSendReturnsRemoteMessageKey() throws Exception {
        token();
        server.expect(requestTo(API + "/messages/send"))
                .andRespond(withSuccess("{\"id\":\"remote-1\",\"threadId\":\"thread-1\"}",
                        MediaType.APPLICATION_JSON));

        var submission = provider.send(account(null), message(), null);

        assertThat(submission.key()).isEqualTo("remote-1");
        assertThat(submission.threadKey()).isEqualTo("thread-1");
        server.verify();
    }

    @Test
    void buildsAuthorizationUrlWithPkceAndOfflineGmailScope() {
        String url = provider.authorization("state-123", "challenge-xyz");
        assertThat(url).startsWith("https://accounts.google.com/o/oauth2/v2/auth");
        assertThat(url).contains("client_id=client");
        assertThat(url).contains("redirect_uri=http%3A%2F%2Flocalhost%2Fcallback");
        assertThat(url).contains("scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fgmail.modify");
        assertThat(url).contains("access_type=offline");
        assertThat(url).contains("prompt=consent");
        assertThat(url).contains("state=state-123");
        assertThat(url).contains("code_challenge=challenge-xyz");
        assertThat(url).contains("code_challenge_method=S256");
        assertThat(url).doesNotContain("secret", "code_verifier");
    }

    @Test
    void exchangesCodeWithPkceAndReadsTheAuthorizedProfile() {
        server.expect(requestTo(TOKENS)).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(containsString("grant_type=authorization_code")))
                .andExpect(content().string(containsString("code=fixture-code")))
                .andExpect(content().string(containsString("code_verifier=fixture-verifier")))
                .andExpect(content().string(containsString("redirect_uri=http%3A%2F%2Flocalhost%2Fcallback")))
                .andRespond(withSuccess("{\"access_token\":\"test-access\",\"refresh_token\":\"fixture-refresh\"}",
                        MediaType.APPLICATION_JSON));
        get("/profile", "{\"emailAddress\":\"fixture@example.net\"}");

        var connected = provider.exchange("fixture-code", "fixture-verifier");

        assertThat(connected.email()).isEqualTo("fixture@example.net");
        assertThat(connected.refreshToken()).isEqualTo("fixture-refresh");
        assertThat(connected.toString()).doesNotContain("fixture-refresh");
        server.verify();
    }

    @Test
    void resolvesProxyFromExplicitOrEnvironmentUrls() {
        var explicit = GmailProvider.resolveProxy("http://127.0.0.1:7897", "http://127.0.0.1:8888", null);
        assertThat(explicit).isPresent();
        assertThat(explicit.get().getHostString()).isEqualTo("127.0.0.1");
        assertThat(explicit.get().getPort()).isEqualTo(7897);

        var bareHostPort = GmailProvider.resolveProxy(null, "127.0.0.1:7890", null);
        assertThat(bareHostPort).isPresent();
        assertThat(bareHostPort.get().getPort()).isEqualTo(7890);

        assertThat(GmailProvider.resolveProxy(" ", "", null)).isEmpty();
    }

    private static final String TOKENS = "https://oauth2.googleapis.com/token";

    private MimeMessage message() throws Exception {
        var message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom("test@example.net");
        message.setRecipients(Message.RecipientType.TO, "alice@example.com");
        message.setSubject("test");
        message.setText("body");
        message.saveChanges();
        return message;
    }

    private void token() {
        server.expect(requestTo(TOKENS))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("refresh_token=refresh")))
                .andRespond(withSuccess("{\"access_token\":\"test-access\"}", MediaType.APPLICATION_JSON));
    }

    private void get(String path, String content) {
        server.expect(requestTo(API + path)).andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-access"))
                .andRespond(withSuccess(content, MediaType.APPLICATION_JSON));
    }

    private void mime(String id) {
        String raw = Base64.getUrlEncoder().encodeToString("Subject: Test\r\n\r\nBody".getBytes(StandardCharsets.UTF_8));
        get("/messages/" + id + "?format=raw", "{\"raw\":\"" + raw + "\"}");
    }

    private MailProvider.Account account(String cursor) {
        return new MailProvider.Account(1, 1, "GMAIL", "test@example.net", "refresh", cursor);
    }
}
