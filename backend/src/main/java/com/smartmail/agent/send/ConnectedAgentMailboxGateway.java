package com.smartmail.agent.send;

import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.MailboxKind;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.mail.dto.SendMailRequest;
import com.smartmail.provider.ProviderMailService;
import org.springframework.stereotype.Component;

/**
 * 已连接邮箱（Gmail / IMAP-SMTP）的发信网关。所有提交都通过现有
 * Provider 路径完成，因此 Gmail API、QQ 和旧账号兼容逻辑保持不变。
 */
@Component
public class ConnectedAgentMailboxGateway implements AgentMailboxGateway {

    private final ProviderMailService provider;

    public ConnectedAgentMailboxGateway(ProviderMailService provider) {
        this.provider = provider;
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
        SendMailRequest request = new SendMailRequest(
                message.to(), message.cc(), message.bcc(), message.subject(),
                message.contentText(), message.contentHtml(), message.pendingAttachmentIds(), null,
                principal.mailboxId());
        try {
            return AgentSubmission.submitted(provider.sendForUser(principal.userId(), principal.mailboxId(), request));
        } catch (BusinessException ex) {
            String reason = ex.getMessage() == null ? "邮件提交失败" : ex.getMessage();
            // Provider 明确表示“结果未知”时不能当作可安全重试的失败。
            if (reason.contains("结果未知")) {
                return AgentSubmission.unknown("邮件已发起提交但结果未知，请先检查发件箱再决定是否重试");
            }
            return AgentSubmission.failed(reason);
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
