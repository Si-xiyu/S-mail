package com.smartmail.bot.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.bot.entity.BotSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BotSessionMapper extends BaseMapper<BotSession> {

    /**
     * 锁定会话行，串行化同一会话的并发写入。必须在事务内调用。
     */
    @Select("SELECT * FROM bot_session WHERE id = #{sessionId} FOR UPDATE")
    BotSession selectByIdForUpdate(@Param("sessionId") Long sessionId);

    /**
     * 会话列表一次查询完成：左连接数据库计算出的最后一条消息，只投影摘要字段。
     */
    @Select("""
            <script>
            SELECT s.id, s.bot_id, s.title, s.kind, s.created_at, s.updated_at, s.last_message_at,
                   lm.role AS last_message_role, lm.content AS last_message_content
            FROM bot_session s
            LEFT JOIN bot_message lm ON lm.id = (
                SELECT m.id FROM bot_message m
                WHERE m.session_id = s.id
                ORDER BY m.created_at DESC, m.id DESC
                LIMIT 1
            )
            WHERE s.user_id = #{userId} AND s.bot_id = #{botId}
            <if test="kind != null">AND s.kind = #{kind}</if>
            ORDER BY s.last_message_at DESC, s.id DESC
            </script>
            """)
    List<BotSessionSummaryRow> listSummaries(
            @Param("userId") Long userId,
            @Param("botId") String botId,
            @Param("kind") String kind
    );
}
