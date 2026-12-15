package com.smartmail.server.config;

import com.fasterxml.jackson.core.StreamReadConstraints;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JacksonConfig {
    /**
     * Inline base64 attachments need a larger string limit than Jackson's 20M-character default,
     * while the request-size filter still bounds the whole request.
     */
    @Bean
    Jackson2ObjectMapperBuilderCustomizer nativeMailJacksonConstraints() {
        return builder -> builder.postConfigurer(mapper -> mapper.getFactory()
                .setStreamReadConstraints(StreamReadConstraints.builder()
                        .maxStringLength(64 * 1024 * 1024).build()));
    }
}
