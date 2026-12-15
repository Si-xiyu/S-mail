package com.smartmail.agentkey.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.agentkey.entity.AgentAccessAudit;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentAccessAuditMapper extends BaseMapper<AgentAccessAudit> {

    /**
     * 只返回当前用户在同一邮箱内、读取详情动作且 resource 精确等于该 item 的允许审计行。
     * 两个 resource 候选对应账号型与原生型邮箱 ID；两者都指向同一个 mail_account.id。
     * 拒绝事件不进入详情归因，它们已在通知中展示。
     */
    @Select("""
            SELECT * FROM agent_access_audit
            WHERE user_id = #{userId}
              AND mailbox_id = #{mailboxId}
              AND action = 'READ_DETAIL'
              AND decision = 'ALLOW'
              AND (resource = #{accountResource} OR resource = #{nativeResource})
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<AgentAccessAudit> listItemDetailAudits(@Param("userId") Long userId,
                                                @Param("mailboxId") Long mailboxId,
                                                @Param("accountResource") String accountResource,
                                                @Param("nativeResource") String nativeResource,
                                                @Param("limit") int limit);
}
