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
}
