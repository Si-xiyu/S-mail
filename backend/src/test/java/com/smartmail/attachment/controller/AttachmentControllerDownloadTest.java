package com.smartmail.attachment.controller;

import com.smartmail.attachment.service.AttachmentService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AttachmentControllerDownloadTest {

    @Test
    void downloadEncodesChineseFilenameInUtf8AttachmentHeader() throws Exception {
        AttachmentService service = mock(AttachmentService.class);
        Resource resource = new ByteArrayResource("hello".getBytes()) {
            @Override
            public String getFilename() {
                return "实训中期答辩模板.txt";
            }
        };
        when(service.download(5L)).thenReturn(resource);
        when(service.getMimeType(5L)).thenReturn("text/plain;charset=UTF-8");

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AttachmentController(service)).build();
        mockMvc.perform(get("/api/v1/attachments/5/download"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("filename*=UTF-8''")));
    }
}
