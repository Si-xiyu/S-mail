package com.smartmail.provider;

import jakarta.mail.internet.MimeMessage;

import java.time.Instant;
import java.util.List;
import java.util.Set;

interface MailProvider {
    String type();

    Batch sync(Account account, Set<String> newestCachedKeys) throws Exception;

    void updateFlags(Account account, String key, Boolean read, Boolean starred) throws Exception;

    Submission send(Account account, MimeMessage message, String threadKey) throws Exception;

    /** 发信成功后回调，用于原生邮箱绑定本地邮件与 Server submission。默认无操作。 */
    default void afterSend(Account account, long localMailId, Submission submission) {
    }

    record Account(long id, long userId, String provider, String email, String secret, String cursor, long revision) {
        Account(long id, long userId, String provider, String email, String secret, String cursor) {
            this(id, userId, provider, email, secret, cursor, 0);
        }

        @Override
        public String toString() {
            return "Account[id=" + id + ", userId=" + userId + ", provider=" + provider + "]";
        }
    }

    record Change(String key, String threadKey, String folder, boolean read, boolean starred, Instant receivedAt,
                  byte[] mime, boolean removed) {}

    record Batch(String cursor, List<Change> changes) {}

    record Submission(String key, String threadKey) {}
}
