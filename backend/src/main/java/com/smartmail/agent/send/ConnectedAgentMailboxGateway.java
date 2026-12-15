package com.smartmail.agent.send;

import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.AgentKeyService;
import com.smartmail.agent.key.MailboxKind;
import com.smartmail.agent.key.SendPolicy;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.mail.dto.SendMailRequest;
import com.smartmail.provider.MailSendException;
import com.smartmail.provider.ProviderMailService;
import org.springframework.stereotype.Component;

/**
 * 已连接邮箱（Gmail / IMAP-SMTP）的发信网关。所有提交都通过现有
 * Provider 路径完成，因此 Gmail API、QQ 和旧账号兼容逻辑保持不变。
 */
@Component
public class ConnectedAgentMailboxGateway implements AgentMailboxGateway {

    private final ProviderMailService provider;
    private final AgentKeyService keys;

    public ConnectedAgentMailboxGateway(ProviderMailService provider, AgentKeyService keys) {
        this.provider = provider;
        this.keys = keys;
    }

    @Override
    public String resolveEmail(AgentKeyPrincipal principal) {
        requireConnected(principal);
        try {
            String email = provider.mailboxEmail(principal.userId(), principal.mailboxId());
            if (email == null || email.isBlank()) {
                throw new BusinessException(409, "Key 绑定邮箱不存在或未连接");
            }
            return email;
        } catch (BusinessException ex) {
            throw new BusinessException(409, "Key 绑定邮箱不存在或已删除");
        }
    }

    @Override
    public AgentSubmission submit(AgentKeyPrincipal principal, String expectedFromEmail, AgentOutgoingMessage message) {
        String actualFrom;
        try {
            actualFrom = resolveEmail(principal);
        } catch (BusinessException ex) {
            return AgentSubmission.failed(ex.getMessage());
        }
        if (expectedFromEmail == null || !expectedFromEmail.equalsIgnoreCase(actualFrom)) {
            return AgentSubmission.failed("Key 绑定邮箱身份已变化，请重新发起审批请求");
        }
        // 尽量缩短撤销与提交之间的窗口：真正调用 Provider 前再读取一次 Key 与绑定邮箱。
        var current = keys.findRevalidated(principal.keyId());
        if (current.isEmpty()
                || current.get().sendPolicy() == SendPolicy.FORBIDDEN
                || current.get().userId() != principal.userId()
                || current.get().mailboxId() != principal.mailboxId()
                || current.get().mailboxKind() != principal.mailboxKind()
                || !current.get().mailboxEmail().equalsIgnoreCase(actualFrom)) {
            return AgentSubmission.failed("Agent Key 已撤销或绑定邮箱已变化，邮件未提交");
        }
        if (message.expectedPolicy() == SendPolicy.DIRECT && current.get().sendPolicy() != SendPolicy.DIRECT) {
            return AgentSubmission.failed("Key 发信规则已收紧，邮件未提交，请按当前规则重新发起");
        }
        SendMailRequest request = new SendMailRequest(
                message.to(), message.cc(), message.bcc(), message.subject(),
                message.contentText(), message.contentHtml(), message.pendingAttachmentIds(), null,
                principal.mailboxId());
        try {
            return AgentSubmission.submitted(provider.sendForUser(principal.userId(), principal.mailboxId(), request));
        } catch (MailSendException ex) {
            String reason = ex.getMessage() == null ? "邮件提交失败" : ex.getMessage();
            if (ex.getOutcome() == MailSendException.Outcome.NOT_SUBMITTED) {
                return AgentSubmission.failed(reason);
            }
            return AgentSubmission.unknown(reason + "，请先检查发件箱再决定是否重试");
        } catch (BusinessException ex) {
            String reason = ex.getMessage() == null ? "邮件提交失败" : ex.getMessage();
            // 只有明确属于参数/账号/附件预检的普通业务异常才能判定为未提交；
            // 来源不明的异常一律按结果未知处理，避免自动重试造成重复投递。
            if (reason.contains("已断开") || reason.contains("不存在") || reason.contains("无权")
                    || reason.contains("无效") || reason.contains("参数")) {
                return AgentSubmission.failed(reason);
            }
            return AgentSubmission.unknown("邮件提交结果未知，请先检查发件箱再决定是否重试");
        } catch (RuntimeException ex) {
            return AgentSubmission.unknown("邮件已发起提交但结果未知，请先检查发件箱再决定是否重试");
        }
    }

    private void requireConnected(AgentKeyPrincipal principal) {
        if (principal.mailboxKind() != MailboxKind.CONNECTED) {
            throw new BusinessException(400, "该邮箱类型尚未接入发信网关");
        }
    }
}
