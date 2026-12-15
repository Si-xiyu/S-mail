package com.smartmail.agent.key;

import java.util.Optional;

/**
 * Agent Key 校验契约，由 A03.2 的 Key 管理实现。A04 只依赖此接口。
 *
 * <p>{@link #authenticate(String)} 用于每次 Agent 请求，必须校验原始 Key 是否存在、未撤销，
 * 并返回 Key 绑定的账户、邮箱和当前发信规则。实现方不得把原始 Key 写日志。</p>
 *
 * <p>{@link #revalidate(String)} 用于批准、重试等执行前重查。它必须重新读取 Key 与绑定邮箱的当前状态，
 * 而不是信任待审批记录里保存的快照。返回 {@link Optional#empty()} 表示 Key 已撤销、绑定邮箱已删除
 * 或 Key 与邮箱的绑定关系不再有效；返回的 {@link AgentKeyPrincipal#sendPolicy()} 为
 * {@link SendPolicy#FORBIDDEN} 时也不得执行。</p>
 *
 * <p>真实实现应使用不可逆摘要保存 Key；仓库内的
 * {@link StubAgentKeyAuthorizer} 只用于开发联调和测试替身。</p>
 */
public interface AgentKeyAuthorizer {

    Optional<AgentKeyPrincipal> authenticate(String rawKey);

    Optional<AgentKeyPrincipal> revalidate(String keyId);
}
