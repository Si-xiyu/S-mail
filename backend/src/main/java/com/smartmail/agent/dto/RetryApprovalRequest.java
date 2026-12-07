package com.smartmail.agent.dto;

public record RetryApprovalRequest(Boolean confirmResubmit) {
    public boolean confirmed() {
        return Boolean.TRUE.equals(confirmResubmit);
    }
}
