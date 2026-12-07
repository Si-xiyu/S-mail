package com.smartmail.mailbox.service;

import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailboxServiceStateTransitionTest {
    private MailboxItemMapper mailboxMapper;
    private CategoryService categoryService;
    private MailboxService service;

    @BeforeEach
    void setUp() {
        mailboxMapper = mock(MailboxItemMapper.class);
        categoryService = mock(CategoryService.class);
        service = new MailboxService(mailboxMapper, mock(MailMessageMapper.class), categoryService);
        UserContext.set(new CurrentUser(1L, "user@smartmail.local", "User"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void sentAndTrashItemsRejectNormalMoves() {
        MailboxItem sent = item(1L, "SENT");
        when(mailboxMapper.selectById(1L)).thenReturn(sent);
        assertThatThrownBy(() -> service.move(1L, "INBOX"))
                .isInstanceOf(BusinessException.class);

        MailboxItem trash = item(2L, "TRASH");
        trash.setOriginalFolder("INBOX");
        when(mailboxMapper.selectById(2L)).thenReturn(trash);
        assertThatThrownBy(() -> service.move(2L, "JUNK"))
                .isInstanceOf(BusinessException.class);

        verify(mailboxMapper, never()).updateById(sent);
        verify(mailboxMapper, never()).updateById(trash);
    }

    @Test
    void deleteAndRestorePreserveOriginalFolder() {
        MailboxItem item = item(3L, "SENT");
        when(mailboxMapper.selectById(3L)).thenReturn(item);

        service.delete(3L);
        assertThat(item.getFolder()).isEqualTo("TRASH");
        assertThat(item.getOriginalFolder()).isEqualTo("SENT");

        service.move(3L, "RESTORE");
        assertThat(item.getFolder()).isEqualTo("SENT");
        assertThat(item.getOriginalFolder()).isNull();
        verify(mailboxMapper, times(2)).updateById(item);
    }

    @Test
    void deletingFromTrashPermanentlyHidesOnlyTheMailboxItem() {
        MailboxItem item = item(4L, "TRASH");
        item.setOriginalFolder("INBOX");
        when(mailboxMapper.selectById(4L)).thenReturn(item);

        service.delete(4L);

        assertThat(item.getDeletedFlag()).isTrue();
        assertThat(item.getFolder()).isEqualTo("TRASH");
        verify(mailboxMapper).updateById(item);
    }

    @Test
    void movingJunkBackToInboxRemovesJunkLabel() {
        MailboxItem item = item(5L, "JUNK");
        MailCategory junk = category(40L, CategoryService.DEFAULT_JUNK);
        MailCategory other = category(41L, CategoryService.DEFAULT_OTHER);
        when(mailboxMapper.selectById(5L)).thenReturn(item);
        when(categoryService.findDefaultCategory(1L, CategoryService.DEFAULT_JUNK)).thenReturn(junk);
        when(categoryService.findDefaultCategory(1L, CategoryService.DEFAULT_OTHER)).thenReturn(other);
        when(categoryService.listCategoriesForMail(item.getMailId(), 1L)).thenReturn(List.of());

        service.move(5L, "INBOX");

        assertThat(item.getFolder()).isEqualTo("INBOX");
        verify(categoryService).removeCategoryForUser(item.getMailId(), 1L, 40L);
        verify(categoryService).assignCategory(item.getMailId(), 41L, "MANUAL");
    }

    @Test
    void batchReadAndDeleteOperateOnAllItems() {
        MailboxItem item1 = item(10L, "INBOX");
        MailboxItem item2 = item(11L, "INBOX");
        when(mailboxMapper.selectById(10L)).thenReturn(item1);
        when(mailboxMapper.selectById(11L)).thenReturn(item2);

        service.batchRead(List.of(10L, 11L), true);
        assertThat(item1.getReadFlag()).isTrue();
        assertThat(item2.getReadFlag()).isTrue();

        service.batchDelete(List.of(10L, 11L));
        assertThat(item1.getFolder()).isEqualTo("TRASH");
        assertThat(item2.getFolder()).isEqualTo("TRASH");
    }

    @Test
    void archiveAndRestorePreserveArchiveFolder() {
        MailboxItem item = item(12L, "INBOX");
        when(mailboxMapper.selectById(12L)).thenReturn(item);

        service.move(12L, "ARCHIVE");
        assertThat(item.getFolder()).isEqualTo("ARCHIVE");

        service.delete(12L);
        assertThat(item.getFolder()).isEqualTo("TRASH");
        assertThat(item.getOriginalFolder()).isEqualTo("ARCHIVE");

        service.move(12L, "RESTORE");
        assertThat(item.getFolder()).isEqualTo("ARCHIVE");

        service.move(12L, "INBOX");
        assertThat(item.getFolder()).isEqualTo("INBOX");
    }

    private MailboxItem item(Long id, String folder) {
        MailboxItem item = new MailboxItem();
        item.setId(id);
        item.setUserId(1L);
        item.setMailId(900L + id);
        item.setFolder(folder);
        item.setDeletedFlag(false);
        return item;
    }

    private MailCategory category(Long id, String name) {
        MailCategory category = new MailCategory();
        category.setId(id);
        category.setUserId(1L);
        category.setName(name);
        return category;
    }
}
