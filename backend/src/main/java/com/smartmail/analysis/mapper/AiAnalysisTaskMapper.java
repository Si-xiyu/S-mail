package com.smartmail.analysis.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.analysis.entity.AiAnalysisTask;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AiAnalysisTaskMapper extends BaseMapper<AiAnalysisTask> {

    @Select("""
            SELECT * FROM ai_analysis_task
            WHERE status = 'PENDING'
            ORDER BY created_at
            LIMIT #{limit}
            """)
    List<AiAnalysisTask> listPending(int limit);

    @Select("""
            SELECT * FROM ai_analysis_task
            WHERE mail_id = #{mailId}
              AND user_id = #{userId}
            ORDER BY created_at DESC
            LIMIT 1
            """)
    AiAnalysisTask findLatestByMailAndUser(@Param("mailId") Long mailId, @Param("userId") Long userId);

    @Select("""
            SELECT * FROM ai_analysis_task
            WHERE item_id = #{itemId}
              AND user_id = #{userId}
            ORDER BY created_at DESC
            LIMIT 1
            """)
    AiAnalysisTask findLatestByItemAndUser(@Param("itemId") Long itemId, @Param("userId") Long userId);

    @Delete("""
            DELETE FROM ai_analysis_task
            WHERE user_id = #{userId}
              AND account_id = #{accountId}
            """)
    int deleteByUserAndAccount(@Param("userId") Long userId, @Param("accountId") Long accountId);

    @Delete("""
            <script>
            DELETE FROM ai_analysis_task
            WHERE user_id = #{userId}
              AND item_id IN
              <foreach item="itemId" collection="itemIds" open="(" separator="," close=")">
                #{itemId}
              </foreach>
            </script>
            """)
    int deleteByUserAndItemIds(@Param("userId") Long userId, @Param("itemIds") List<Long> itemIds);
}
