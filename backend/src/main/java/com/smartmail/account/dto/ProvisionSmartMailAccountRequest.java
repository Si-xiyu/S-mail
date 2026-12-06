package com.smartmail.account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProvisionSmartMailAccountRequest(
        @NotBlank(message = "邮箱前缀不能为空")
        @Size(min = 2, max = 64, message = "邮箱前缀长度需在 2-64 位之间")
        String prefix,
        @Size(max = 64, message = "显示名称不能超过 64 位")
        String displayName,
        String inviteCode
) {
}
