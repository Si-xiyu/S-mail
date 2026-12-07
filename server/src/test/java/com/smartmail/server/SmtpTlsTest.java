package com.smartmail.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.server.smtp.NativeSmtpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native_smtp_tls;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "smartmail.server.storage-path=${java.io.tmpdir}/smartmail-native-smtp-tls",
        "smartmail.server.token=test-token",
        "smartmail.server.domain=smail.test",
        "smartmail.server.smtp.enabled=true",
        "smartmail.server.smtp.port=0",
        "smartmail.server.smtp.host=127.0.0.1",
        "smartmail.server.smtp.hostname=mx.smail.test",
        "smartmail.server.delivery.mode=disabled"
})
@AutoConfigureMockMvc
class SmtpTlsTest {
    private static final String TOKEN = "test-token";
    private static final String BASE = "/internal/v1/native/mailboxes";
    private static final Path KEYSTORE = createKeystore();

    @DynamicPropertySource
    static void tls(DynamicPropertyRegistry registry) {
        registry.add("smartmail.server.smtp.tls.enabled", () -> true);
        registry.add("smartmail.server.smtp.tls.keystore", KEYSTORE::toString);
        registry.add("smartmail.server.smtp.tls.keystore-password", () -> "changeit");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired NativeSmtpServer smtp;

    @Test
    void acceptsMailAfterStartTls() throws Exception {
        JsonNode mailbox = create("tls-" + UUID.randomUUID().toString().substring(0, 8));
        String address = mailbox.get("address").asText();
        String raw = "From: Alice <alice@gmail.com>\r\n"
                + "To: " + address + "\r\n"
                + "Subject: over TLS\r\n"
                + "Message-ID: <" + UUID.randomUUID() + "@gmail.com>\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n"
                + "\r\n"
                + "encrypted body\r\n";
        String result;
        try (SmtpTestClient client = new SmtpTestClient(smtp.getPort())) {
            result = client.deliverTls("alice@gmail.com", address, raw);
        }
        assertThat(result).startsWith("250 2.0.0");
        mvc.perform(get(BASE + "/" + mailbox.get("id").asText() + "/messages")
                        .header("X-SMail-Server-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].subject").value("over TLS"));
    }

    private JsonNode create(String localPart) throws Exception {
        MvcResult result = mvc.perform(post(BASE).header("X-SMail-Server-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"localPart\":\"" + localPart + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static Path createKeystore() {
        try {
            Path dir = Files.createTempDirectory("smartmail-smtp-tls-");
            Path keystore = dir.resolve("smtp.p12");
            Process process = new ProcessBuilder("keytool", "-genkeypair", "-alias", "smtp",
                    "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=localhost",
                    "-storetype", "PKCS12", "-keystore", keystore.toString(),
                    "-storepass", "changeit", "-keypass", "changeit", "-noprompt")
                    .redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes());
            int code = process.waitFor();
            if (code != 0) throw new IllegalStateException("keytool failed: " + output);
            return keystore;
        } catch (Exception ex) {
            throw new IllegalStateException("cannot create test keystore", ex);
        }
    }
}
