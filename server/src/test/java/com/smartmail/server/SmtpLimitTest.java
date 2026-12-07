package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.smtp.NativeSmtpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_smtp_limit;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-smtp-limit",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=true",
        "smartmail.server.smtp.port=0",
        "smartmail.server.smtp.host=127.0.0.1",
        "smartmail.server.smtp.hostname=mx.smail.test",
        "smartmail.server.delivery.mode=disabled",
        "smartmail.server.max-message-bytes=1024"
})
@AutoConfigureMockMvc
class SmtpLimitTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired NativeSmtpServer smtp;

    @Test
    void oversizedMessageIsRejectedWith552AndNotStored() throws Exception {
        MvcResult created = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"limit-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode mailbox = json.readTree(created.getResponse().getContentAsString());
        String address = mailbox.get("address").asText();
        String raw = "From: Alice <alice@gmail.com>\r\n"
                + "To: " + address + "\r\n"
                + "Subject: too large\r\n"
                + "Message-ID: <" + UUID.randomUUID() + "@gmail.com>\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                + "x".repeat(2048) + "\r\n";
        String result;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            result = client.deliver("alice@gmail.com", address, raw);
        }
        assertThat(result).startsWith("552 5.3.4");
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(jsonPath("$.total").value(0));
    }
}
