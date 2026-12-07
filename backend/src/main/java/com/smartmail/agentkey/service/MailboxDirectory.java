package com.smartmail.agentkey.service;

import java.util.Optional;

/**
 * Resolves mailbox internal IDs. The account implementation covers connected Gmail,
 * QQ and project mailboxes; native mailbox support supplies another implementation
 * with the same contract.
 */
public interface MailboxDirectory {

    Optional<MailboxIdentity> find(MailboxRef ref);

    Optional<MailboxIdentity> findOwned(Long userId, MailboxRef ref);
}
