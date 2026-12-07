package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_lifecycle;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-lifecycle",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=false"
})
@AutoConfigureMockMvc
class MailboxLifecycleTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void createAndConflictAndAuth() throws Exception {
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"review\",\"displayName\":\"Review\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        JsonNode created = create("review");
        assertThat(created.get("address").asText()).isEqualTo("review@smail.test");
        assertThat(created.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(created.get("id").asText()).isNotBlank();

        mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"review\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADDRESS_IN_USE"));

        mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"postmaster\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LOCAL_PART"));

        mvc.perform(get(BASE).param("address", "review@smail.test")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(created.get("id").asText()));
    }

    @Test
    void wrongConfirmationDoesNotDeleteAndDeleteIsIdempotent() throws Exception {
        JsonNode created = create("confirm");
        String id = created.get("id").asText();

        mvc.perform(delete(BASE + "/" + id).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"other@smail.test\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ADDRESS_MISMATCH"));

        mvc.perform(get(BASE + "/" + id).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk());

        mvc.perform(delete(BASE + "/" + id).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"confirm@smail.test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.alreadyDeleted").value(false));

        mvc.perform(get(BASE + "/" + id).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("MAILBOX_DELETED"))
                .andExpect(jsonPath("$.mailboxId").value(id))
                .andExpect(jsonPath("$.address").value("confirm@smail.test"));

        mvc.perform(get(BASE + "/" + id + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone());

        mvc.perform(delete(BASE + "/" + id).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"CONFIRM@smail.test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyDeleted").value(true));
    }

    @Test
    void recreateGetsNewIdAndOldIdStaysDead() throws Exception {
        JsonNode first = create("rebuild");
        String oldId = first.get("id").asText();
        mvc.perform(delete(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"rebuild@smail.test\"}"))
                .andExpect(status().isOk());

        JsonNode second = create("rebuild");
        String newId = second.get("id").asText();
        assertThat(newId).isNotEqualTo(oldId);
        assertThat(second.get("generation").asInt()).isEqualTo(2);

        mvc.perform(get(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone());
        mvc.perform(get(BASE + "/" + oldId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isGone());
        mvc.perform(get(BASE + "/" + newId + "/messages").header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // Retrying the old deletion must only be idempotent for the old id; the new mailbox remains active.
        mvc.perform(delete(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"rebuild@smail.test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyDeleted").value(true));
        mvc.perform(get(BASE + "/" + newId).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void frameworkClientErrorsAreNotReportedAs500() throws Exception {
        mvc.perform(get(BASE).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isBadRequest());
        JsonNode created = create("http-errors");
        mvc.perform(get(BASE + "/" + created.get("id").asText() + "/messages?limit=abc")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put(BASE).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/internal/v1/native/does-not-exist")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isNotFound());
    }

    @Test
    void unknownAddressAndInvalidLocalPart() throws Exception {
        mvc.perform(get(BASE).param("address", "nobody@smail.test")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MAILBOX_NOT_FOUND"));
        mvc.perform(get(BASE).param("address", "bad..dots@smail.test")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LOCAL_PART"));

        mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"bad..dots\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LOCAL_PART"));
    }

    @Test
    void orphanedClaimIsHealedWhenAddressIsRecreated() throws Exception {
        JsonNode first = create("orphan");
        String oldId = first.get("id").asText();
        // Simulate a crash that removed the mailbox row but left its claim behind.
        jdbc.update("DELETE FROM native_mailbox WHERE id = ?", oldId);
        JsonNode recreated = create("orphan");
        assertThat(recreated.get("id").asText()).isNotEqualTo(oldId);
        mvc.perform(get(BASE + "/" + oldId).header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isNotFound());
    }

    @Test
    void retryOfAnInProgressDeletionReportsAlreadyDeleted() throws Exception {
        JsonNode created = create("deleting");
        String id = created.get("id").asText();
        jdbc.update("UPDATE native_mailbox SET status = 'DELETING' WHERE id = ?", id);
        mvc.perform(delete(BASE + "/" + id).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"deleting@smail.test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.alreadyDeleted").value(true));
        JsonNode recreated = create("deleting");
        assertThat(recreated.get("id").asText()).isNotEqualTo(id);
    }

    private JsonNode create(String localPart) throws Exception {
        MvcResult result = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"" + localPart + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }
}
