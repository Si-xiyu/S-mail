package com.smartmail.integration;

import com.smartmail.agent.approval.AgentApprovalService;
import org.springframework.beans.factory.ObjectProvider;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.nativemail.MailboxAuthorityHook;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * A05.3 删除原生邮箱时调用 A03/A04 的真实服务：撤销该邮箱全部 Key、取消未执行审批并清理审批附件。
 * 显式 @Order(0) 让本适配器先于 JdbcKeyApprovalHook 的兜底 SQL 执行。
 */
@Component
@Order(0)
public class AgentModuleAuthorityHook implements MailboxAuthorityHook {
    private static final String REASON = "native mailbox permanently deleted";

    private final com.smartmail.agentkey.service.AgentKeyService keys;
    private final ObjectProvider<AgentApprovalService> approvals;

    public AgentModuleAuthorityHook(com.smartmail.agentkey.service.AgentKeyService keys,
                                    ObjectProvider<AgentApprovalService> approvals) {
        this.keys = keys;
        this.approvals = approvals;
    }

    @Override
    public CloseResult close(long accountId, long userId) {
        int revoked = keys.revokeAllForMailbox(MailboxRef.account(accountId), REASON);
        int cancelled = approvals.getObject().cancelByMailbox(userId, accountId, REASON);
        return new CloseResult(revoked, cancelled);
    }
}
