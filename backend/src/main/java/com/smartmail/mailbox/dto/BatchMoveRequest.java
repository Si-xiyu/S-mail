package com.smartmail.mailbox.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record BatchMoveRequest(
        @NotEmpty(message = "请选择至少一封邮件")
        List<Long> itemIds,
        @NotBlank(message = "目标文件夹不能为空")
        String folder
) {
}
