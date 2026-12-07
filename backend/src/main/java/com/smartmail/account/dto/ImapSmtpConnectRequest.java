package com.smartmail.account.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ImapSmtpConnectRequest(
        @NotBlank(message = "邮箱地址不能为空")
        @Email(message = "邮箱地址格式不正确")
        String emailAddress,
        @NotBlank(message = "邮箱授权码或应用专用密码不能为空")
        String authCode,
        @Size(max = 64, message = "显示名称不能超过 64 位")
        String displayName,
        String preset,
        String imapHost,
        Integer imapPort,
        String imapSecurity,
        String smtpHost,
        Integer smtpPort,
        String smtpSecurity
) {
}
