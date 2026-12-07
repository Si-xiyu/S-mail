package com.smartmail.agent.send;

import com.smartmail.agent.key.AgentKeyPrincipal;

/**
 * 把审批通过或直发的邮件交给实际邮箱资源。A04 先实现已连接邮箱，
 * A05 的原生邮箱通过实现此接口并扩展路由接入。
 */
public interface AgentMailboxGateway {

    /**
     * 读取 Key 当前绑定邮箱的实际地址。Key 记录里的地址只作为快照，
     * 发信身份以这里返回的邮箱资源为准。
     */
    String resolveEmail(AgentKeyPrincipal principal);

    /**
     * 提交一封邮件。expectedFromEmail 是审批请求创建时固定的邮箱身份，
     * 网关必须确认当前邮箱地址仍与之一致。
     */
    AgentSubmission submit(AgentKeyPrincipal principal, String expectedFromEmail, AgentOutgoingMessage message);
}
