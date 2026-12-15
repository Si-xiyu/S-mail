package com.smartmail.agent.key;

/**
 * Core 校验 Agent Key 后得到的可信身份。
 *
 * @param keyId        Key 的内部 ID，用于审批记录与执行前重查
 * @param userId       Key 所属的 SMail 账户
 * @param mailboxKind  绑定邮箱资源类型
 * @param mailboxId    绑定邮箱的内部 ID
 * @param mailboxEmail 绑定邮箱地址，发信时作为 From 身份
 * @param sendPolicy   该 Key 当前生效的发信规则
 */
public record AgentKeyPrincipal(
        String keyId,
        long userId,
        MailboxKind mailboxKind,
        long mailboxId,
        String mailboxEmail,
        SendPolicy sendPolicy
) {
    public AgentKeyPrincipal(String keyId, long userId, long mailboxId, String mailboxEmail, SendPolicy sendPolicy) {
        this(keyId, userId, MailboxKind.CONNECTED, mailboxId, mailboxEmail, sendPolicy);
    }

    @Override
    public String toString() {
        return "AgentKeyPrincipal[keyId=" + keyId + ", userId=" + userId + ", mailboxKind=" + mailboxKind
                + ", mailboxId=" + mailboxId + ", sendPolicy=" + sendPolicy + "]";
    }
}
