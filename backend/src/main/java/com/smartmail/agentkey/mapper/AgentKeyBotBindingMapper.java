package com.smartmail.agentkey.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.agentkey.entity.AgentKeyBotBinding;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentKeyBotBindingMapper extends BaseMapper<AgentKeyBotBinding> {

    @Select("SELECT * FROM agent_key_bot_binding WHERE key_id = #{keyId} LIMIT 1")
    AgentKeyBotBinding findByKeyId(@Param("keyId") Long keyId);

    @Select("""
            <script>
            SELECT * FROM agent_key_bot_binding
            WHERE key_id IN
            <foreach item="id" collection="keyIds" open="(" separator="," close=")">
              #{id}
            </foreach>
            </script>
            """)
    List<AgentKeyBotBinding> listByKeyIds(@Param("keyIds") List<Long> keyIds);

    /**
     * 只返回属于当前用户和该邮箱的 Key 绑定。详情归因不能仅凭审计行里的 key_id
     * 就相信归属，必须同时满足 Key 表上的 user_id 与 mailbox_id。
     */
    @Select("""
            <script>
            SELECT b.* FROM agent_key_bot_binding b
            JOIN agent_api_key k ON k.id = b.key_id
            WHERE k.user_id = #{userId}
              AND k.mailbox_id = #{mailboxId}
              AND b.key_id IN
            <foreach item="id" collection="keyIds" open="(" separator="," close=")">
              #{id}
            </foreach>
            </script>
            """)
    List<AgentKeyBotBinding> listOwnedByKeyIds(@Param("userId") long userId,
                                               @Param("mailboxId") long mailboxId,
                                               @Param("keyIds") List<Long> keyIds);
}
