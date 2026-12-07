package com.smartmail.mail.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.mail.entity.MailMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface MailMessageMapper extends BaseMapper<MailMessage> {
    /**
     * 根据 threadId 获取线程内的所有邮件
     */
    @Select("""
            SELECT * FROM mail_message
            WHERE thread_id = #{threadId}
            ORDER BY sent_at ASC
            """)
    List<MailMessage> findByThreadId(Long threadId);

    /**
     * 根据 parentMailId 获取所有回复
     */
    @Select("""
            SELECT * FROM mail_message
            WHERE parent_mail_id = #{parentMailId}
            ORDER BY sent_at ASC
            """)
    List<MailMessage> findByParentMailId(Long parentMailId);

    @Select("""
            SELECT * FROM mail_message
            WHERE account_id = #{accountId}
              AND rfc_message_id = #{rfcMessageId}
            LIMIT 1
            """)
    MailMessage findByAccountAndRfcMessageId(@Param("accountId") Long accountId,
                                             @Param("rfcMessageId") String rfcMessageId);

    @Select("""
            SELECT mm.* FROM mail_message mm
            JOIN mailbox_item mi ON mi.mail_id = mm.id
            WHERE mi.user_id = #{userId}
              AND mm.rfc_message_id = #{rfcMessageId}
            ORDER BY mm.id DESC
            LIMIT 1
            """)
    MailMessage findVisibleByUserAndRfcMessageId(@Param("userId") Long userId,
                                                 @Param("rfcMessageId") String rfcMessageId);
}

