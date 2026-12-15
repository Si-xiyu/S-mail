package com.smartmail.agent.approval;

/**
 * 待审批请求状态。SUBMITTING 只是执行者认领，不代表已经提交成功。
 */
public final class ApprovalStatus {
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String SUBMITTING = "SUBMITTING";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String FAILED = "FAILED";
    public static final String UNKNOWN = "UNKNOWN";
    public static final String REJECTED = "REJECTED";
    public static final String CANCELLED = "CANCELLED";

    private ApprovalStatus() {
    }

    /** 尚未开始提交，可以被取消。 */
    public static boolean isUnexecuted(String status) {
        return PENDING.equals(status) || APPROVED.equals(status);
    }

    public static boolean isFinal(String status) {
        return SUBMITTED.equals(status) || REJECTED.equals(status) || CANCELLED.equals(status);
    }

    public static String requireListFilter(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.trim().toUpperCase(java.util.Locale.ROOT);
        for (String allowed : new String[]{PENDING, APPROVED, SUBMITTING, SUBMITTED, FAILED, UNKNOWN, REJECTED, CANCELLED}) {
            if (allowed.equals(normalized)) {
                return allowed;
            }
        }
        throw new IllegalArgumentException("未知审批状态: " + status);
    }
}
