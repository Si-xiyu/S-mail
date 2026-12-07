package com.smartmail.agentkey.service;

import com.smartmail.common.exception.BusinessException;

import java.util.Locale;

/**
 * A mailbox internal identity. V1 connected mailboxes use type ACCOUNT and the
 * mail_account primary key. Native mailboxes can be added as another type without
 * changing the Key contract.
 */
public record MailboxRef(String type, Long id) {

    public static final String ACCOUNT = "ACCOUNT";
    public static final String NATIVE = "NATIVE";

    public MailboxRef {
        if (type == null || type.isBlank()) {
            throw new BusinessException(400, "邮箱类型不能为空");
        }
        if (id == null || id <= 0) {
            throw new BusinessException(400, "邮箱 ID 无效");
        }
        type = type.trim().toUpperCase(Locale.ROOT);
        if (!ACCOUNT.equals(type) && !NATIVE.equals(type)) {
            throw new BusinessException(400, "暂不支持的邮箱类型: " + type);
        }
    }

    public static MailboxRef of(String type, Long id) {
        return new MailboxRef(type, id);
    }

    public static MailboxRef account(Long id) {
        return new MailboxRef(ACCOUNT, id);
    }

    public String resource() {
        return type + ":" + id;
    }
}
