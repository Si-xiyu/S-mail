package com.smartmail.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.agent.entity.AgentSendRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AgentSendRequestMapper extends BaseMapper<AgentSendRequest> {

    @Select("""
            SELECT * FROM agent_send_request
            WHERE request_id = #{requestId} AND user_id = #{userId}
            LIMIT 1
            """)
    AgentSendRequest findByRequestIdAndUser(@Param("requestId") String requestId, @Param("userId") long userId);

    @Select("""
            SELECT * FROM agent_send_request
            WHERE request_id = #{requestId}
            LIMIT 1
            """)
    AgentSendRequest findByRequestId(@Param("requestId") String requestId);

    @Select("""
            SELECT * FROM agent_send_request
            WHERE key_id = #{keyId} AND user_id = #{userId} AND client_request_id = #{clientRequestId}
            LIMIT 1
            """)
    AgentSendRequest findByKeyAndClientRequestId(@Param("keyId") String keyId,
                                                 @Param("userId") long userId,
                                                 @Param("clientRequestId") String clientRequestId);

    @Select("""
            <script>
            SELECT * FROM agent_send_request
            WHERE user_id = #{userId}
            <if test="mailboxId != null"> AND mailbox_id = #{mailboxId}</if>
            <if test="status != null"> AND status = #{status}</if>
            <if test="sendPolicy != null"> AND send_policy = #{sendPolicy}</if>
            ORDER BY created_at DESC, request_id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AgentSendRequest> listByUser(@Param("userId") long userId,
                                      @Param("mailboxId") Long mailboxId,
                                      @Param("status") String status,
                                      @Param("sendPolicy") String sendPolicy,
                                      @Param("limit") long limit,
                                      @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM agent_send_request
            WHERE user_id = #{userId}
            <if test="mailboxId != null"> AND mailbox_id = #{mailboxId}</if>
            <if test="status != null"> AND status = #{status}</if>
            <if test="sendPolicy != null"> AND send_policy = #{sendPolicy}</if>
            </script>
            """)
    long countByUser(@Param("userId") long userId,
                     @Param("mailboxId") Long mailboxId,
                     @Param("status") String status,
                     @Param("sendPolicy") String sendPolicy);

    @Update("""
            UPDATE agent_send_request
            SET status = 'APPROVED', approved_at = #{now}, updated_at = #{now}, version = version + 1
            WHERE request_id = #{requestId} AND user_id = #{userId} AND status = 'PENDING'
            """)
    int markApprovedIfPending(@Param("requestId") String requestId,
                              @Param("userId") long userId,
                              @Param("now") LocalDateTime now);

    /** 只有一个执行者能把 APPROVED/FAILED/UNKNOWN 认领为 SUBMITTING。 */
    @Update("""
            UPDATE agent_send_request
            SET status = 'SUBMITTING', submitting_at = #{now}, updated_at = #{now},
                attempts = attempts + 1, version = version + 1,
                error_message = NULL, result_json = NULL, submitted_at = NULL, completed_at = NULL
            WHERE request_id = #{requestId} AND user_id = #{userId}
              AND status = #{expectedStatus} AND version = #{expectedVersion}
            """)
    int claimForSubmission(@Param("requestId") String requestId,
                           @Param("userId") long userId,
                           @Param("expectedStatus") String expectedStatus,
                           @Param("expectedVersion") long expectedVersion,
                           @Param("now") LocalDateTime now);

    /** 只有已认领 SUBMITTING 的请求才能写提交结果。 */
    @Update("""
            UPDATE agent_send_request
            SET status = #{status}, result_json = #{resultJson}, error_message = #{errorMessage},
                submitted_at = #{submittedAt}, completed_at = #{now}, updated_at = #{now},
                version = version + 1
            WHERE request_id = #{requestId} AND user_id = #{userId}
              AND status = 'SUBMITTING' AND version = #{expectedVersion}
            """)
    int completeSubmission(@Param("requestId") String requestId,
                           @Param("userId") long userId,
                           @Param("status") String status,
                           @Param("resultJson") String resultJson,
                           @Param("errorMessage") String errorMessage,
                           @Param("submittedAt") LocalDateTime submittedAt,
                           @Param("expectedVersion") long expectedVersion,
                           @Param("now") LocalDateTime now);

    @Update("""
            UPDATE agent_send_request
            SET status = 'REJECTED', reject_reason = #{reason}, rejected_at = #{now},
                completed_at = #{now}, updated_at = #{now}, version = version + 1
            WHERE request_id = #{requestId} AND user_id = #{userId} AND status = 'PENDING'
            """)
    int markRejectedIfPending(@Param("requestId") String requestId,
                              @Param("userId") long userId,
                              @Param("reason") String reason,
                              @Param("now") LocalDateTime now);

    @Update("""
            UPDATE agent_send_request
            SET status = 'CANCELLED', cancel_reason = #{reason}, cancelled_at = #{now},
                completed_at = #{now}, updated_at = #{now}, version = version + 1,
                result_json = NULL, error_message = NULL
            WHERE request_id = #{requestId} AND user_id = #{userId}
              AND status IN ('PENDING', 'APPROVED')
            """)
    int cancelIfUnexecuted(@Param("requestId") String requestId,
                           @Param("userId") long userId,
                           @Param("reason") String reason,
                           @Param("now") LocalDateTime now);


    /** 进程在提交中退出时，超时后转为 UNKNOWN，允许用户确认后重试。 */
    @Update("""
            UPDATE agent_send_request
            SET status = 'UNKNOWN', error_message = #{reason},
                completed_at = #{now}, updated_at = #{now}, version = version + 1
            WHERE request_id = #{requestId} AND user_id = #{userId}
              AND status = 'SUBMITTING' AND submitting_at < #{cutoff}
            """)
    int markStaleSubmittingUnknown(@Param("requestId") String requestId,
                                   @Param("userId") long userId,
                                   @Param("reason") String reason,
                                   @Param("cutoff") LocalDateTime cutoff,
                                   @Param("now") LocalDateTime now);

    @Update("""
            UPDATE agent_send_request
            SET status = 'CANCELLED', cancel_reason = #{reason}, cancelled_at = #{now},
                completed_at = #{now}, updated_at = #{now}, version = version + 1,
                result_json = NULL, error_message = NULL
            WHERE request_id = #{requestId} AND user_id = #{userId}
              AND status IN ('FAILED', 'UNKNOWN')
            """)
    int cancelIfRetryable(@Param("requestId") String requestId,
                          @Param("userId") long userId,
                          @Param("reason") String reason,
                          @Param("now") LocalDateTime now);

    @Update("""
            UPDATE agent_send_request
            SET status = 'CANCELLED', cancel_reason = #{reason}, cancelled_at = #{now},
                completed_at = #{now}, updated_at = #{now}, version = version + 1,
                result_json = NULL, error_message = NULL
            WHERE request_id = #{requestId} AND user_id = #{userId} AND status = 'SUBMITTING'
            """)
    int cancelIfSubmitting(@Param("requestId") String requestId,
                           @Param("userId") long userId,
                           @Param("reason") String reason,
                           @Param("now") LocalDateTime now);

    @Update("""
            UPDATE agent_send_request
            SET status = 'CANCELLED', cancel_reason = #{reason}, cancelled_at = #{now},
                completed_at = #{now}, updated_at = #{now}, version = version + 1
            WHERE user_id = #{userId} AND mailbox_id = #{mailboxId}
              AND status IN ('PENDING', 'APPROVED')
            """)
    int cancelByMailbox(@Param("userId") long userId,
                        @Param("mailboxId") long mailboxId,
                        @Param("reason") String reason,
                        @Param("now") LocalDateTime now);

    @Select("""
            SELECT * FROM agent_send_request
            WHERE key_id = #{keyId} AND status = #{status}
            ORDER BY created_at ASC
            """)
    List<AgentSendRequest> listByKeyAndStatus(@Param("keyId") String keyId,
                                              @Param("status") String status);

    /**
     * 按归属（用户 + 邮箱）分页扫描已提交发信记录。JSON 不依赖方言函数，调用方在 Java
     * 中解析 result_json 并核对 mailId 完全相等；稳定排序保证分批扫描不会跳过或重复。
     */
    @Select("""
            SELECT * FROM agent_send_request
            WHERE user_id = #{userId}
              AND mailbox_id = #{mailboxId}
              AND status = 'SUBMITTED'
              AND result_json IS NOT NULL
            ORDER BY submitted_at DESC, created_at DESC, request_id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<AgentSendRequest> scanSubmittedForMail(@Param("userId") long userId,
                                                @Param("mailboxId") long mailboxId,
                                                @Param("limit") int limit,
                                                @Param("offset") long offset);

    @Update("""
            UPDATE agent_send_request
            SET status = 'CANCELLED', cancel_reason = #{reason}, cancelled_at = #{now},
                completed_at = #{now}, updated_at = #{now}, version = version + 1
            WHERE key_id = #{keyId} AND status IN ('PENDING', 'APPROVED')
            """)
    int cancelByKey(@Param("keyId") String keyId,
                    @Param("reason") String reason,
                    @Param("now") LocalDateTime now);
}
