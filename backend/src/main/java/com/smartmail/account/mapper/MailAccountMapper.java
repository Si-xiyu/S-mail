package com.smartmail.account.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.account.entity.MailAccount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface MailAccountMapper extends BaseMapper<MailAccount> {

    @Select("""
            SELECT * FROM mail_account
            WHERE user_id = #{userId}
            ORDER BY id ASC
            """)
    List<MailAccount> listByUser(@Param("userId") Long userId);

    @Select("""
            SELECT * FROM mail_account
            WHERE user_id = #{userId}
              AND status = 'ACTIVE'
            ORDER BY id ASC
            """)
    List<MailAccount> listActiveByUser(@Param("userId") Long userId);

    @Select("""
            SELECT * FROM mail_account
            WHERE id = #{accountId}
              AND user_id = #{userId}
            LIMIT 1
            """)
    MailAccount findByIdAndUser(@Param("accountId") Long accountId, @Param("userId") Long userId);

    @Select("""
            SELECT * FROM mail_account
            WHERE provider_type = 'SMARTMAIL'
              AND LOWER(email_address) = LOWER(#{emailAddress})
              AND status = 'ACTIVE'
            LIMIT 1
            """)
    MailAccount findActiveSmartMailByEmail(@Param("emailAddress") String emailAddress);

    @Select("""
            SELECT COUNT(*) FROM mail_account
            WHERE provider_type = 'SMARTMAIL'
              AND LOWER(email_address) = LOWER(#{emailAddress})
            """)
    long countSmartMailByEmail(@Param("emailAddress") String emailAddress);

    @Select("""
            SELECT COUNT(*) FROM mail_account
            WHERE user_id = #{userId}
              AND status = 'ACTIVE'
            """)
    long countActiveByUser(@Param("userId") Long userId);

    @Select("""
            SELECT * FROM mail_account
            WHERE provider_type = #{providerType}
              AND status = 'ACTIVE'
            ORDER BY id ASC
            """)
    List<MailAccount> listActiveByProviderType(@Param("providerType") String providerType);

    @Select("""
            SELECT * FROM mail_account
            WHERE user_id = #{userId}
              AND provider_type = #{providerType}
              AND LOWER(email_address) = LOWER(#{emailAddress})
            LIMIT 1
            """)
    MailAccount findByUserProviderAndEmail(@Param("userId") Long userId,
                                             @Param("providerType") String providerType,
                                             @Param("emailAddress") String emailAddress);
}
