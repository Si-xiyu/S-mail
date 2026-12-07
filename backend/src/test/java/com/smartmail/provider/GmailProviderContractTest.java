package com.smartmail.provider;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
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

    private void token() {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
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
