package com.smartmail.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.ai.entity.AgentPendingAction;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface AgentPendingActionMapper extends BaseMapper<AgentPendingAction> {

    @Select("""
            SELECT * FROM agent_pending_action
            WHERE action_id = #{actionId}
              AND user_id = #{userId}
            LIMIT 1
            """)
    AgentPendingAction findByActionIdAndUser(@Param("actionId") String actionId, @Param("userId") Long userId);

    @Update("""
            UPDATE agent_pending_action
            SET status = 'EXECUTED',
                executed_at = #{executedAt}
            WHERE action_id = #{actionId}
              AND user_id = #{userId}
              AND status = 'PENDING'
            """)
    int markExecutedIfPending(
            @Param("actionId") String actionId,
            @Param("userId") Long userId,
            @Param("executedAt") LocalDateTime executedAt
    );

    @Update("""
            UPDATE agent_pending_action
            SET status = #{status}
            WHERE action_id = #{actionId}
              AND user_id = #{userId}
            """)
    int markStatus(
            @Param("actionId") String actionId,
            @Param("userId") Long userId,
            @Param("status") String status
    );
}
