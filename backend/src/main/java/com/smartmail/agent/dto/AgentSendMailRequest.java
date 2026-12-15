package com.smartmail.agent.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Agent 发信请求。发件人固定取 Key 绑定邮箱，请求中不存在 from 字段。
 */
public record AgentSendMailRequest(
        @NotEmpty @Size(max = 100) List<@NotBlank @Size(max = 320) String> to,
        @Size(max = 100) List<@NotBlank @Size(max = 320) String> cc,
        @Size(max = 100) List<@NotBlank @Size(max = 320) String> bcc,
        @NotBlank @Size(max = 255) String subject,
        @Size(max = 1_000_000) String contentText,
        @Size(max = 1_000_000) String contentHtml,
        @Size(max = 10) List<@NotNull @Valid Attachment> attachments,
        @Size(max = 128) String clientRequestId
) {
    public record Attachment(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 128) String mimeType,
            @NotBlank @Size(max = 28_000_000) String contentBase64
    ) {
    }
}
