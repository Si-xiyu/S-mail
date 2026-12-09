package com.smartmail.attachment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.attachment.entity.PendingAttachment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface PendingAttachmentMapper extends BaseMapper<PendingAttachment> {

    @Select("""
            SELECT * FROM pending_attachment
            WHERE id = #{id}
              AND uploader_id = #{uploaderId}
              AND status = 'UPLOADED'
            """)
    PendingAttachment findOwnedPending(@Param("id") Long id, @Param("uploaderId") Long uploaderId);

    @Select("""
            SELECT * FROM pending_attachment
            WHERE id = #{id}
              AND uploader_id = #{uploaderId}
              AND status = 'CLAIMED'
            """)
    PendingAttachment findOwnedClaimed(@Param("id") Long id, @Param("uploaderId") Long uploaderId);

    /**
     * 原子占用附件，避免两个并发发信同时把同一附件提交到远端。
     * 只有 UPLOADED 状态能被占用，返回 0 表示已被占用/已绑定/无权操作。
     */
    @Update("""
            UPDATE pending_attachment
            SET status = 'CLAIMED', updated_at = #{updatedAt}
            WHERE id = #{id}
              AND uploader_id = #{uploaderId}
              AND status = 'UPLOADED'
            """)
    int claim(@Param("id") Long id, @Param("uploaderId") Long uploaderId,
              @Param("updatedAt") LocalDateTime updatedAt);

    /** 远程提交失败时释放本次占用，允许用同一意图重试。 */
    @Update("""
            UPDATE pending_attachment
            SET status = 'UPLOADED', updated_at = #{updatedAt}
            WHERE id = #{id}
              AND uploader_id = #{uploaderId}
              AND status = 'CLAIMED'
            """)
    int release(@Param("id") Long id, @Param("uploaderId") Long uploaderId,
                @Param("updatedAt") LocalDateTime updatedAt);

    @Select("""
            SELECT * FROM pending_attachment
            WHERE uploader_id = #{uploaderId}
              AND status = 'UPLOADED'
            ORDER BY created_at DESC
            """)
    List<PendingAttachment> listByUploader(Long uploaderId);
}
