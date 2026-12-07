package com.smartmail.server.domain;

public record SubmissionRecipient(String submissionId, String address, String status, int attempts, String lastError) {
    public boolean pending() { return "PENDING".equals(status); }
    public boolean delivered() { return "DELIVERED".equals(status); }
    public boolean failed() { return "FAILED".equals(status); }
}
