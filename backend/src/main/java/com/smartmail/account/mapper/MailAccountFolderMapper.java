package com.smartmail.account.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.account.entity.MailAccountFolder;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface MailAccountFolderMapper extends BaseMapper<MailAccountFolder> {

    @Select("""
            SELECT * FROM mail_account_folder
            WHERE account_id = #{accountId}
            ORDER BY id ASC
            """)
    List<MailAccountFolder> listByAccount(@Param("accountId") Long accountId);

    @Select("""
            SELECT * FROM mail_account_folder
            WHERE account_id = #{accountId}
              AND remote_folder_name = #{remoteFolderName}
            LIMIT 1
            """)
    MailAccountFolder findByAccountAndRemoteName(@Param("accountId") Long accountId,
                                                   @Param("remoteFolderName") String remoteFolderName);

    @Delete("""
            DELETE FROM mail_account_folder
            WHERE user_id = #{userId}
              AND account_id = #{accountId}
            """)
    int deleteByUserAndAccount(@Param("userId") Long userId, @Param("accountId") Long accountId);
}
