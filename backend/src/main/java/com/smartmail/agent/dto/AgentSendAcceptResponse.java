package com.smartmail.agent.dto;

import com.smartmail.agent.send.AgentSubmission;

/**
 * Agent 发信接口的受理结果。PENDING 表示仅创建了待审批请求，没有提交邮件。
 */
public record AgentSendAcceptResponse(
        String requestId,
        String status,
        String sendPolicy,
        String mailboxEmail,
        AgentSubmission result,
        String message
) {
}
