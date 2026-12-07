package com.smartmail.search.service;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.internal.dto.InternalMailSearchResponse;
import com.smartmail.internal.service.InternalToolService;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MailSearchRankerAndInternalSearchTest {

    @Test
    void rankerScoresCjkAndEnglishQueriesAndExtractsBestSnippet() {
        var now = LocalDateTime.of(2026, 12, 7, 10, 0);
        var c1 = new MailSearchRanker.SearchCandidate(
                1L, "每周例会纪要", "alice@qq.com", null,
                "今天例会讨论了前端页面与数据库表结构。", now.minusHours(2)
        );
        var c2 = new MailSearchRanker.SearchCandidate(
                2L, "课程项目答辩日程确认", "teacher@qq.com", null,
                "请各组于周五下午两点的课程项目答辩前提交最终报告，答辩时间每人十分钟。", now.minusHours(1)
        );

        var scores = MailSearchRanker.scoreCandidates("课程项目答辩", List.of(c1, c2), 40);
        assertThat(scores.get(2L).score()).isGreaterThan(scores.get(1L).score());
        assertThat(scores.get(2L).matchedTerms()).isNotEmpty();
        assertThat(scores.get(2L).snippet()).contains("答辩");
    }

    @Test
    void internalSearchFiltersByAccountSenderAndDateAndRanksByBm25() {
        MailMessageMapper mailMapper = mock(MailMessageMapper.class);
        MailboxItemMapper mailboxMapper = mock(MailboxItemMapper.class);
        MailAccountMapper accountMapper = mock(MailAccountMapper.class);

        InternalToolService service = new InternalToolService(
                mailMapper,
                mock(MailRecipientMapper.class),
                mailboxMapper,
                mock(MailAiResultMapper.class),
                mock(CategoryService.class),
                accountMapper
        );

        MailAccount qqAcc = new MailAccount();
        qqAcc.setId(5L);
        qqAcc.setUserId(1L);
        qqAcc.setEmailAddress("myqq@qq.com");
        qqAcc.setProviderType("IMAP_SMTP");
        when(accountMapper.listByUser(1L)).thenReturn(List.of(qqAcc));

        MailboxItem item1 = item(10L, 100L, 5L, "INBOX", LocalDateTime.of(2026, 12, 7, 9, 0));
        MailboxItem item2 = item(11L, 101L, 5L, "INBOX", LocalDateTime.of(2026, 12, 6, 9, 0));
        MailboxItem item3 = item(12L, 102L, 1L, "INBOX", LocalDateTime.of(2026, 12, 7, 9, 0));
        when(mailboxMapper.listVisibleByUser(1L)).thenReturn(List.of(item1, item2, item3));

        MailMessage msg1 = msg(100L, "mentor@qq.com", "毕业论文答辩安排", "本周五请准时参加答辩试讲。", "IMAP_SMTP");
        MailMessage msg2 = msg(101L, "mentor@qq.com", "其他通知", "这是昨天的普通邮件。", "IMAP_SMTP");
        MailMessage msg3 = msg(102L, "mentor@qq.com", "毕业论文答辩安排", "另一账户邮件", "SMARTMAIL");
        when(mailMapper.selectBatchIds(anySet())).thenAnswer(inv -> {
            Set<Long> ids = inv.getArgument(0);
            return List.of(msg1, msg2, msg3).stream().filter(m -> ids.contains(m.getId())).toList();
        });

        List<InternalMailSearchResponse> results = service.search(
                1L,
                "毕业论文答辩",
                "INBOX",
                5L,
                "mentor@qq.com",
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 7),
                10
        );

        assertThat(results).singleElement().satisfies(res -> {
            assertThat(res.itemId()).isEqualTo(10L);
            assertThat(res.accountId()).isEqualTo(5L);
            assertThat(res.accountEmail()).isEqualTo("myqq@qq.com");
            assertThat(res.providerType()).isEqualTo("IMAP_SMTP");
            assertThat(res.score()).isGreaterThan(0.0);
            assertThat(res.matchedTerms()).isNotEmpty();
        });

        // Blank keyword with metadata filters returns recent filtered items with score 1.0
        List<InternalMailSearchResponse> recentByAccount = service.search(
                1L, "", null, 5L, null, null, null, 10
        );
        assertThat(recentByAccount).hasSize(2);
    }

    private MailboxItem item(Long itemId, Long mailId, Long accountId, String folder, LocalDateTime receivedAt) {
        MailboxItem item = new MailboxItem();
        item.setId(itemId);
        item.setUserId(1L);
        item.setMailId(mailId);
        item.setAccountId(accountId);
        item.setFolder(folder);
        item.setReadFlag(false);
        item.setStarFlag(false);
        item.setDeletedFlag(false);
        item.setPriority("NORMAL");
        item.setReceivedAt(receivedAt);
        return item;
    }

    private MailMessage msg(Long id, String sender, String subject, String content, String providerType) {
        MailMessage m = new MailMessage();
        m.setId(id);
        m.setSenderEmail(sender);
        m.setSubject(subject);
        m.setContentText(content);
        m.setProviderType(providerType);
        return m;
    }
}
