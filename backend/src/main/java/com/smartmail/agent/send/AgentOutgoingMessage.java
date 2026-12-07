package com.smartmail.agent.send;

import java.util.List;

/** 已经校验、准备提交给 Provider 的邮件内容。 */
public record AgentOutgoingMessage(
        List<String> to,
        List<String> cc,
        List<String> bcc,
        String subject,
        String contentText,
        String contentHtml,
        List<Long> pendingAttachmentIds
) {
    public AgentOutgoingMessage {
        to = to == null ? List.of() : List.copyOf(to);
        cc = cc == null ? List.of() : List.copyOf(cc);
        bcc = bcc == null ? List.of() : List.copyOf(bcc);
        pendingAttachmentIds = pendingAttachmentIds == null ? List.of() : List.copyOf(pendingAttachmentIds);
    }
}
