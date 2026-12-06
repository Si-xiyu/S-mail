package com.smartmail.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.user.entity.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {
    @Select("SELECT * FROM sys_user WHERE email = #{email} LIMIT 1")
    SysUser findByEmail(String email);

    @Update("""
            UPDATE sys_user
            SET default_account_id = #{defaultAccountId},
                updated_at = #{updatedAt}
            WHERE id = #{userId}
            """)
    int updateDefaultAccountId(@Param("userId") Long userId,
                               @Param("defaultAccountId") Long defaultAccountId,
                               @Param("updatedAt") LocalDateTime updatedAt);
}
