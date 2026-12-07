package com.smartmail.provider;

import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.Transport;

/**
 * Seam around Jakarta Mail so the sync/send logic can be exercised without a
 * live IMAP or SMTP server.
 */
interface ImapSmtpConnectionFactory {
    Store connectImap(ImapSmtpSettings settings, String email, String secret) throws MessagingException;

    Transport connectSmtp(ImapSmtpSettings settings, String email, String secret) throws MessagingException;
}
