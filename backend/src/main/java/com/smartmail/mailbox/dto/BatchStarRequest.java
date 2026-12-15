package com.smartmail.mailbox.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record BatchStarRequest(
        @NotEmpty(message = "请选择至少一封邮件")
        List<Long> itemIds,
        Boolean starred
) {
}
