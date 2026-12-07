package com.smartmail.agentkey.service;

/**
 * Resolved mailbox owner and address used for Key identity and audit.
 */
public record MailboxIdentity(MailboxRef ref, Long ownerUserId, String address, String provider) {
}
