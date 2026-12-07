package com.smartmail.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.agent.entity.AgentSendAttachment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentSendAttachmentMapper extends BaseMapper<AgentSendAttachment> {

    @Select("""
            SELECT * FROM agent_send_attachment
            WHERE request_id = #{requestId}
            ORDER BY id ASC
            """)
    List<AgentSendAttachment> listByRequestId(@Param("requestId") String requestId);
}
