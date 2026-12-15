package com.smartmail.provider;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MimeContentTest {
    static final byte[] INVALID_HEADER_MESSAGE = """
            From: author@example.net
            Subject: broken
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="b"

            --b
            Content-Type: /
            Content-Disposition: attachment; filename="broken.bin"

            Body.
            --b--
            """.getBytes(StandardCharsets.UTF_8);

    @Test
    void malformedMultipartMessageIsRejectedByTheParser() {
        assertThatThrownBy(() -> new MimeContent(INVALID_HEADER_MESSAGE)).isInstanceOf(Exception.class);
    }

    @Test
    void validMessageStillParsesBodyAndMessageId() throws Exception {
        byte[] raw = """
                From: author@example.net
                Subject: valid
                Message-ID: <valid@example.net>
                MIME-Version: 1.0
                Content-Type: text/plain; charset=UTF-8

                Body.
                """.getBytes(StandardCharsets.UTF_8);

        var parsed = new MimeContent(raw);

        assertThat(parsed.messageId()).isEqualTo("<valid@example.net>");
        assertThat(parsed.plain).contains("Body.");
    }
}
