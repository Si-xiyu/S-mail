package com.smartmail.mailbox.service;

import com.smartmail.category.service.CategoryService;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MailboxServiceScopeTest {

    private MailboxItemMapper mailboxMapper;
    private MailMessageMapper mailMapper;
    private CategoryService categoryService;
    private MailboxService mailboxService;

    @BeforeEach
    void setUp() {
        mailboxMapper = mock(MailboxItemMapper.class);
        mailMapper = mock(MailMessageMapper.class);
        categoryService = mock(CategoryService.class);
        mailboxService = new MailboxService(mailboxMapper, mailMapper, categoryService);
        UserContext.set(new CurrentUser(1L, "user@smartmail.local", "User"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void listInMailboxScopeUsesAccountScopedQuery() {
        MailboxItem item = item(3L, 103L, 10L);
        when(mailboxMapper.listByAccountFolder(1L, 10L, "INBOX", 20L, 0L)).thenReturn(List.of(item));
        when(mailboxMapper.countByAccountFolder(1L, 10L, "INBOX")).thenReturn(1L);
        when(mailMapper.selectById(103L)).thenReturn(message(103L, "Scoped mail"));
        when(categoryService.listCategoriesForMail(103L, 1L)).thenReturn(List.of());

        var page = mailboxService.list("inbox", 1, 20, 10L);

        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.records()).singleElement().satisfies(record -> {
            assertThat(record.itemId()).isEqualTo(3L);
            assertThat(record.accountId()).isEqualTo(10L);
        });
    }

    @Test
    void categoryListInMailboxScopeStaysInsideThatMailbox() {
        when(categoryService.getMailIdsByCategory(7L, 1L)).thenReturn(List.of(103L, 104L));
        MailboxItem item = item(3L, 103L, 10L);
        when(mailboxMapper.listByMailIdsAndAccount(1L, 10L, List.of(103L, 104L), 20L, 0L))
                .thenReturn(List.of(item));
        when(mailboxMapper.countByMailIdsAndAccount(1L, 10L, List.of(103L, 104L))).thenReturn(1L);
        when(mailMapper.selectById(103L)).thenReturn(message(103L, "Scoped mail"));
        when(categoryService.listCategoriesForMail(103L, 1L)).thenReturn(List.of());

        var page = mailboxService.list("7", 1, 20, 10L);

        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.records()).singleElement().satisfies(record -> assertThat(record.accountId()).isEqualTo(10L));
    }

    private MailboxItem item(Long itemId, Long mailId, Long accountId) {
        MailboxItem item = new MailboxItem();
        item.setId(itemId);
        item.setUserId(1L);
        item.setMailId(mailId);
        item.setAccountId(accountId);
        item.setAccountEmail("mbox@example.com");
        item.setFolder("INBOX");
        item.setReadFlag(false);
        item.setStarFlag(false);
        item.setDeletedFlag(false);
        item.setPriority("NORMAL");
        item.setReceivedAt(LocalDateTime.now());
        return item;
    }

    private MailMessage message(Long id, String subject) {
        MailMessage message = new MailMessage();
        message.setId(id);
        message.setSenderEmail("sender@example.com");
        message.setSubject(subject);
        message.setContentText("Body");
        message.setHasAttachment(false);
        message.setSentAt(LocalDateTime.now());
        return message;
    }
}
