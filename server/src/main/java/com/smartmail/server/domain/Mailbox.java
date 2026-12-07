package com.smartmail.server.domain;

public record Mailbox(
        String id,
        String address,
        String localPart,
        String displayName,
        String status,
        int generation,
        long createdAt,
        Long deletedAt) {
    public boolean active() { return "ACTIVE".equals(status); }
    public boolean deleting() { return "DELETING".equals(status); }
    public boolean deleted() { return "DELETED".equals(status); }
}
