package com.smartmail.mailbox;

import com.smartmail.common.config.DemoDataInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A dev database seeded by an older build has the demo user but no demo account and
 * no account_id on its seed items. Re-running the initializer must upgrade exactly
 * those seed messages, leaving user-created mail unowned.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mailbox-tree-demo-upgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.provider-sync-delay-ms=3600000"
})
class DemoMailboxTreeSeedUpgradeTest {
    private static final String DEMO_ACCOUNT_EMAIL = "demo-qq@qq.com";

    @Autowired DemoDataInitializer initializer;
    @Autowired JdbcTemplate jdbc;

    @Test
    void relinksOnlyLegacySeedMailAndReusesOrCreatesTheDemoAccount() {
        long demoId = jdbc.queryForObject(
                "SELECT id FROM sys_user WHERE email='demo@smartmail.local'", Long.class);
        long existingAccount = demoAccountId(demoId);

        // Simulate an old seed: demo items have no owner and a user-created mail is present.
        jdbc.update("UPDATE mailbox_item SET account_id=NULL, account_email=NULL WHERE user_id=?", demoId);
        long ownMail = insertUserMail(demoId);

        initializer.run(null);

        assertThat(demoAccountId(demoId)).isEqualTo(existingAccount);
        assertThat(linkedSeedCount(demoId)).isPositive();
        assertThat(accountOfMail(demoId, ownMail)).isNull();
        assertThat(linkedSeedCount(teacherId())).isZero();

        // Also cover the old database where the demo account itself is missing.
        jdbc.update("UPDATE mailbox_item SET account_id=NULL, account_email=NULL WHERE user_id=?", demoId);
        jdbc.update("DELETE FROM mail_account WHERE user_id=? AND email=?", demoId, DEMO_ACCOUNT_EMAIL);

        initializer.run(null);

        long createdAccount = demoAccountId(demoId);
        assertThat(createdAccount).isNotEqualTo(existingAccount);
        assertThat(linkedSeedCount(demoId)).isPositive();
        assertThat(accountOfMail(demoId, ownMail)).isNull();
    }

    private long demoAccountId(long demoId) {
        return jdbc.queryForObject(
                "SELECT id FROM mail_account WHERE user_id=? AND email=?", Long.class, demoId, DEMO_ACCOUNT_EMAIL);
    }

    private long teacherId() {
        return jdbc.queryForObject("SELECT id FROM sys_user WHERE email='teacher@smartmail.local'", Long.class);
    }

    private long linkedSeedCount(long userId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM mailbox_item
                WHERE user_id = ?
                  AND account_id IS NOT NULL
                  AND mail_id IN (SELECT id FROM mail_message WHERE message_no LIKE 'SM-DEMO-%')
                """, Long.class, userId);
    }

    private long insertUserMail(long demoId) {
        String messageNo = "SM-USER-UPGRADE-" + UUID.randomUUID();
        jdbc.update("INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text, " +
                        "has_attachment) VALUES(?, ?, 'demo@smartmail.local', 'User mail', 'Body', FALSE)",
                messageNo, demoId);
        long mailId = jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
        jdbc.update("INSERT INTO mailbox_item(user_id, mail_id, folder, read_flag, star_flag, deleted_flag, " +
                        "priority) VALUES(?, ?, 'INBOX', FALSE, FALSE, FALSE, 'NORMAL')",
                demoId, mailId);
        return mailId;
    }

    private Long accountOfMail(long demoId, long mailId) {
        List<Long> rows = jdbc.query(
                "SELECT account_id FROM mailbox_item WHERE user_id=? AND mail_id=?",
                (rs, rowNum) -> (Long) rs.getObject("account_id"), demoId, mailId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
