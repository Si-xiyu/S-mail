package com.smartmail.agentkey.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.agentkey.entity.AgentApiKey;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AgentApiKeyMapper extends BaseMapper<AgentApiKey> {

    @Select("SELECT * FROM agent_api_key WHERE key_hash = #{keyHash} LIMIT 1")
    AgentApiKey findByHash(@Param("keyHash") String keyHash);

    @Select("""
            SELECT * FROM agent_api_key
            WHERE user_id = #{userId}
              AND mailbox_type = #{mailboxType}
              AND mailbox_id = #{mailboxId}
            ORDER BY id DESC
            """)
    List<AgentApiKey> listByMailbox(@Param("userId") Long userId,
                                    @Param("mailboxType") String mailboxType,
                                    @Param("mailboxId") Long mailboxId);

    @Update("""
            UPDATE agent_api_key
            SET last_used_at = #{lastUsedAt}
            WHERE id = #{id} AND status = 'ACTIVE'
            """)
    int touch(@Param("id") Long id, @Param("lastUsedAt") LocalDateTime lastUsedAt);

    @Update("""
            UPDATE agent_api_key
            SET status = 'REVOKED',
                revoked_at = #{revokedAt},
                revoked_reason = #{reason}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND mailbox_type = #{mailboxType}
              AND mailbox_id = #{mailboxId}
              AND status = 'ACTIVE'
            """)
    int revokeOne(@Param("id") Long id,
                  @Param("userId") Long userId,
                  @Param("mailboxType") String mailboxType,
                  @Param("mailboxId") Long mailboxId,
                  @Param("revokedAt") LocalDateTime revokedAt,
                  @Param("reason") String reason);

    @Update("""
            UPDATE agent_api_key
            SET status = 'REVOKED',
                revoked_at = #{revokedAt},
                revoked_reason = #{reason}
            WHERE mailbox_type = #{mailboxType}
              AND mailbox_id = #{mailboxId}
              AND status = 'ACTIVE'
            """)
    int revokeAll(@Param("mailboxType") String mailboxType,
                  @Param("mailboxId") Long mailboxId,
                  @Param("revokedAt") LocalDateTime revokedAt,
                  @Param("reason") String reason);
}
