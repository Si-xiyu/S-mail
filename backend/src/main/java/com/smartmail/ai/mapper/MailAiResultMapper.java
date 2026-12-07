package com.smartmail.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.ai.entity.MailAiResult;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface MailAiResultMapper extends BaseMapper<MailAiResult> {
    @Select("""
            SELECT * FROM mail_ai_result
            WHERE mail_id = #{mailId}
              AND user_id = #{userId}
            ORDER BY created_at DESC
            """)
    List<MailAiResult> listByMailAndUser(@Param("mailId") Long mailId, @Param("userId") Long userId);

    @Delete("""
            DELETE FROM mail_ai_result
            WHERE user_id = #{userId}
              AND account_id = #{accountId}
            """)
    int deleteByUserAndAccount(@Param("userId") Long userId, @Param("accountId") Long accountId);

    @Delete("""
            <script>
            DELETE FROM mail_ai_result
            WHERE user_id = #{userId}
              AND mail_id IN
              <foreach item="mailId" collection="mailIds" open="(" separator="," close=")">
                #{mailId}
              </foreach>
            </script>
            """)
    int deleteByUserAndMailIds(@Param("userId") Long userId, @Param("mailIds") List<Long> mailIds);
}
