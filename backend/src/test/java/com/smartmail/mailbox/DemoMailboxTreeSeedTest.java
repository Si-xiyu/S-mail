package com.smartmail.mailbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Default dev profile must leave the Core tree non-empty: the demo seed creates a
 * cached mail account and attributes the demo user's seeded mailbox items to it.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mailbox-tree-demo-seed;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class DemoMailboxTreeSeedTest {

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;

    @Test
    void defaultDevSeedRendersTheDemoAccountAndItsCachedFolders() throws Exception {
        JsonNode accounts = tree(authorization()).path("accounts");
        assertThat(accounts).isNotEmpty();

        JsonNode demo = null;
        for (JsonNode account : accounts) {
            if ("demo-qq@qq.com".equals(account.path("email").asText())) {
                demo = account;
                break;
            }
        }
        assertThat(demo).as("seeded demo account").isNotNull();
        assertThat(demo.path("provider").asText()).isEqualTo("IMAP");
        assertThat(demo.path("displayName").asText()).isEqualTo("QQ 邮箱");
        assertThat(demo.path("connected").asBoolean()).isFalse();
        assertThat(demo.path("status").asText()).isEqualTo("DISCONNECTED");

        List<String> keys = folderKeys(demo.path("folders"));
        assertThat(keys).containsExactly("INBOX", "DRAFTS", "SENT", "TRASH", "JUNK", "ARCHIVE");
        assertThat(folder(demo, "INBOX").path("count").asLong()).isPositive();
        assertThat(folder(demo, "SENT").path("count").asLong()).isPositive();
        assertThat(folder(demo, "JUNK").path("count").asLong()).isPositive();
        assertThat(demo.path("unreadCount").asLong())
                .isEqualTo(folder(demo, "INBOX").path("unreadCount").asLong()
                        + folder(demo, "JUNK").path("unreadCount").asLong())
                .isPositive();
    }

    private JsonNode tree(String authorization) throws Exception {
        var response = http.perform(get("/api/v1/mailbox/tree").header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private String authorization() throws Exception {
        var response = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", "demo@smartmail.local",
                                "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();
    }

    private static JsonNode folder(JsonNode account, String key) {
        for (JsonNode folder : account.path("folders")) {
            if (key.equals(folder.path("key").asText())) return folder;
        }
        throw new AssertionError("Missing folder " + key);
    }

    private static List<String> folderKeys(JsonNode folders) {
        List<String> keys = new java.util.ArrayList<>();
        for (JsonNode folder : folders) keys.add(folder.path("key").asText());
        return keys;
    }
}
