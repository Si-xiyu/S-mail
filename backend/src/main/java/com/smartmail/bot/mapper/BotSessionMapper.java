package com.smartmail.bot.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.bot.entity.BotSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BotSessionMapper extends BaseMapper<BotSession> {

    @Select("""
            SELECT * FROM bot_session
            WHERE user_id = #{userId} AND bot_id = #{botId}
            ORDER BY last_message_at DESC, id DESC
            """)
    List<BotSession> listByUserAndBot(@Param("userId") Long userId, @Param("botId") String botId);

    @Select("""
            SELECT * FROM bot_session
            WHERE user_id = #{userId} AND bot_id = #{botId} AND kind = #{kind}
            ORDER BY last_message_at DESC, id DESC
            """)
    List<BotSession> listByUserAndBotAndKind(
            @Param("userId") Long userId,
            @Param("botId") String botId,
            @Param("kind") String kind
    );
}
