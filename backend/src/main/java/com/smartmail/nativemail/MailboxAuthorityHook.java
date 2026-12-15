package com.smartmail.nativemail;

/**
 * 永久删除开始前关闭邮箱授权的扩展点。
 *
 * <p>A03（API Key）和 A04（发信审批）各自实现存储。生产集成优先注册调用各自服务的实现
 * （例如 {@code AgentKeyService.revokeAllForMailbox}、{@code AgentApprovalService.cancelByMailbox}），
 * 以获得撤销原因、审批附件清理和状态机语义；{@link JdbcKeyApprovalHook} 只是在两个工作包尚未合入时的
 * 兜底。钩子必须幂等；失败会让删除保持 DELETING 并可重试。
 */
public interface MailboxAuthorityHook {
    CloseResult close(long accountId, long userId);

    record CloseResult(int revokedKeys, int cancelledApprovals) {
        public static CloseResult none() {
            return new CloseResult(0, 0);
        }
    }
}
