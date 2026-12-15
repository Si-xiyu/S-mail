package com.smartmail.agent.send;

import com.smartmail.agent.approval.ApprovalStatus;
import com.smartmail.mail.dto.MailSendResponse;

import java.util.List;

/**
 * 一次提交尝试的结果。FAILED 表示确认未提交，UNKNOWN 表示可能已经提交，
 * 两者在重试时需要区别处理。
 */
public record AgentSubmission(
        String status,
        Long mailId,
        String messageNo,
        List<String> submitted,
        String error
) {
    public AgentSubmission {
        submitted = submitted == null ? List.of() : List.copyOf(submitted);
    }

    public static AgentSubmission submitted(MailSendResponse response) {
        List<String> submitted = response.delivery() == null || response.delivery().submitted() == null
                ? List.of()
                : response.delivery().submitted();
        return new AgentSubmission(ApprovalStatus.SUBMITTED, response.mailId(), response.messageNo(), submitted, null);
    }

    public static AgentSubmission failed(String error) {
        return new AgentSubmission(ApprovalStatus.FAILED, null, null, List.of(), error);
    }

    public static AgentSubmission unknown(String error) {
        return new AgentSubmission(ApprovalStatus.UNKNOWN, null, null, List.of(), error);
    }

    public static AgentSubmission statusOnly(String status, String error) {
        return new AgentSubmission(status, null, null, List.of(), error);
    }

    public boolean accepted() {
        return ApprovalStatus.SUBMITTED.equals(status);
    }

    public boolean retryable() {
        return ApprovalStatus.FAILED.equals(status) || ApprovalStatus.UNKNOWN.equals(status);
    }
}
