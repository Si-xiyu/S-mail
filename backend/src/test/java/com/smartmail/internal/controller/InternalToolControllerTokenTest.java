package com.smartmail.internal.controller;

import com.smartmail.common.exception.GlobalExceptionHandler;
import com.smartmail.internal.service.InternalToolService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InternalToolControllerTokenTest {

    @Test
    void blankConfiguredTokenRejectsBlankAndMissingHeaders() throws Exception {
        InternalToolController controller = new InternalToolController(mock(InternalToolService.class), "");
        MockMvc http = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        http.perform(get("/internal/v1/tools/mails/1").param("userId", "1")
                        .header("X-Internal-Token", ""))
                .andExpect(status().isForbidden());
        http.perform(get("/internal/v1/tools/mails/1").param("userId", "1"))
                .andExpect(status().isForbidden());
    }

    @Test
    void configuredTokenRejectsDifferentValue() throws Exception {
        InternalToolController controller = new InternalToolController(mock(InternalToolService.class), "configured");
        MockMvc http = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        http.perform(get("/internal/v1/tools/mails/1").param("userId", "1")
                        .header("X-Internal-Token", "wrong"))
                .andExpect(status().isForbidden());
    }
}
