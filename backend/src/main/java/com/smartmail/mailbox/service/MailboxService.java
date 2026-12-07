package com.smartmail.mailbox.service;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mailbox.dto.MailboxItemResponse;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.provider.MailProviderRegistry;
import com.smartmail.provider.MailProviderType;
import com.smartmail.provider.model.AccountRef;
import com.smartmail.provider.model.MessageRef;
import com.smartmail.provider.model.MessageUpdate;
import com.smartmail.workspace.dto.MailItemBriefResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Service
public class MailboxService {
    private static final Set<String> MOVABLE_FOLDERS = Set.of("INBOX", "JUNK", "ARCHIVE");

    private final MailboxItemMapper mailboxMapper;
    private final MailMessageMapper mailMapper;
    private final CategoryService categoryService;
    private final MailAccountMapper mailAccountMapper;
    private final MailProviderRegistry providerRegistry;

    public MailboxService(MailboxItemMapper mailboxMapper, MailMessageMapper mailMapper,
                          CategoryService categoryService) {
        this(mailboxMapper, mailMapper, categoryService, null, null);
    }

    @Autowired
    public MailboxService(MailboxItemMapper mailboxMapper, MailMessageMapper mailMapper,
                          CategoryService categoryService, MailAccountMapper mailAccountMapper,
                          MailProviderRegistry providerRegistry) {
        this.mailboxMapper = mailboxMapper;
        this.mailMapper = mailMapper;
        this.categoryService = categoryService;
        this.mailAccountMapper = mailAccountMapper;
        this.providerRegistry = providerRegistry;
    }

    public PageResponse<MailboxItemResponse> list(String folder, long page, long pageSize) {
        Long userId = UserContext.requireUserId();
        long safePage = Math.max(page, 1);
        long safeSize = Math.min(Math.max(pageSize, 1), 50);

        List<MailboxItemResponse> records;
        long total;

        if (isNumeric(folder)) {
            long categoryId = Long.parseLong(folder);
            List<Long> mailIds = categoryService.getMailIdsByCategory(categoryId, userId);

            if (mailIds.isEmpty()) {
                records = List.of();
                total = 0;
            } else {
                records = mailboxMapper
                        .listByMailIds(userId, mailIds, safeSize, (safePage - 1) * safeSize)
                        .stream()
                        .map(this::toResponse)
                        .toList();
                total = mailboxMapper.countByMailIds(userId, mailIds);
            }
        } else {
            String normalized = normalizeFolder(folder);
            records = mailboxMapper
                    .listByFolder(userId, normalized, safeSize, (safePage - 1) * safeSize)
                    .stream()
                    .map(this::toResponse)
                    .toList();
            total = mailboxMapper.countByFolder(userId, normalized);
        }

        return new PageResponse<>(records, total, safePage, safeSize);
    }

    public void markRead(Long itemId, boolean read) {
        MailboxItem item = requireOwnedItem(itemId);
        item.setReadFlag(read);
        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);
        propagateRemoteUpdate(item, new MessageUpdate(read, null, null, null));
    }

    public void star(Long itemId, boolean starred) {
        MailboxItem item = requireOwnedItem(itemId);
        item.setStarFlag(starred);
        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);
        propagateRemoteUpdate(item, new MessageUpdate(null, starred, null, null));
    }

    public void move(Long itemId, String folder) {
        Long userId = UserContext.requireUserId();
        MailboxItem item = requireOwnedItem(itemId);
        String targetFolder = normalizeFolder(folder);

        if ("RESTORE".equals(targetFolder)) {
            if (!"TRASH".equals(item.getFolder())) {
                throw new BusinessException(400, "Only items in trash can be restored");
            }
            if (item.getOriginalFolder() != null) {
                item.setFolder(item.getOriginalFolder());
                item.setOriginalFolder(null);
            } else {
                item.setFolder("INBOX");
            }
        } else {
            if ("TRASH".equals(item.getFolder())) {
                throw new BusinessException(400, "Trash items must be restored explicitly");
            }
            if ("SENT".equals(item.getFolder())) {
                throw new BusinessException(400, "Sent items cannot be moved to inbox or junk");
            }
            if (!MOVABLE_FOLDERS.contains(targetFolder)) {
                throw new BusinessException(400, "Unsupported mailbox folder");
            }

            item.setFolder(targetFolder);
            item.setOriginalFolder(null);
        }

        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);

        MailCategory junkCat = categoryService.findDefaultCategory(userId, CategoryService.DEFAULT_JUNK);
        MailCategory otherCat = categoryService.findDefaultCategory(userId, CategoryService.DEFAULT_OTHER);
        if ("JUNK".equals(item.getFolder()) && junkCat != null) {
            categoryService.assignCategory(item.getMailId(), junkCat.getId(), "MANUAL");
        } else if ("INBOX".equals(item.getFolder()) && junkCat != null) {
            categoryService.removeCategoryForUser(item.getMailId(), userId, junkCat.getId());
            if (categoryService.listCategoriesForMail(item.getMailId(), userId).isEmpty() && otherCat != null) {
                categoryService.assignCategory(item.getMailId(), otherCat.getId(), "MANUAL");
            }
        }
    }

    public void delete(Long itemId) {
        MailboxItem item = requireOwnedItem(itemId);
        if ("TRASH".equals(item.getFolder())) {
            item.setDeletedFlag(true);
        } else {
            item.setOriginalFolder(item.getFolder());
            item.setFolder("TRASH");
        }
        item.setUpdatedAt(LocalDateTime.now());
        mailboxMapper.updateById(item);
    }

    public void changeCategory(Long itemId, Long categoryId) {
        MailboxItem item = requireOwnedItem(itemId);
        categoryService.assignCategory(item.getMailId(), categoryId, "MANUAL");
    }

    public void removeCategory(Long itemId, Long categoryId) {
        Long userId = UserContext.requireUserId();
        MailboxItem item = requireOwnedItem(itemId);
        categoryService.removeCategoryForUser(item.getMailId(), userId, categoryId);
    }

    @Transactional
    public void batchRead(List<Long> itemIds, boolean read) {
        for (Long itemId : itemIds) {
            markRead(itemId, read);
        }
    }

    @Transactional
    public void batchStar(List<Long> itemIds, boolean starred) {
        for (Long itemId : itemIds) {
            star(itemId, starred);
        }
    }

    @Transactional
    public void batchDelete(List<Long> itemIds) {
        for (Long itemId : itemIds) {
            delete(itemId);
        }
    }

    @Transactional
    public void batchMove(List<Long> itemIds, String folder) {
        for (Long itemId : itemIds) {
            move(itemId, folder);
        }
    }

    private MailboxItemResponse toResponse(MailboxItem item) {
        MailMessage message = mailMapper.selectById(item.getMailId());
        if (message == null) {
            throw new BusinessException(500, "邮件消息不存在: mailId=" + item.getMailId());
        }
        String content = message.getContentText() == null ? "" : message.getContentText().replaceAll("\\s+", " ");
        String preview = content.length() > 80 ? content.substring(0, 80) : content;
        List<MailItemBriefResponse.CategoryBrief> categories = categoryService
                .listCategoriesForMail(item.getMailId(), item.getUserId())
                .stream()
                .map(c -> new MailItemBriefResponse.CategoryBrief(c.getId(), c.getName(), c.getColor()))
                .toList();
        return new MailboxItemResponse(
                item.getId(),
                item.getMailId(),
                message.getSenderEmail(),
                message.getSubject(),
                preview,
                item.getFolder(),
                item.getReadFlag(),
                item.getStarFlag(),
                item.getPriority(),
                message.getHasAttachment(),
                item.getReceivedAt(),
                categories
        );
    }

    public void propagateRemoteUpdateIfApplicable(MailboxItem item, MessageUpdate update) {
        if (item == null || update == null) {
            return;
        }
        propagateRemoteUpdate(item, update);
    }

    private void propagateRemoteUpdate(MailboxItem item, MessageUpdate update) {
        if (mailAccountMapper == null || providerRegistry == null || item.getAccountId() == null) {
            return;
        }
        MailAccount account = mailAccountMapper.selectById(item.getAccountId());
        if (account == null || !"ACTIVE".equals(account.getStatus())) {
            return;
        }
        if (!MailProviderType.IMAP_SMTP.name().equals(account.getProviderType())) {
            return;
        }
        AccountRef ref = new AccountRef(
                account.getId(),
                account.getUserId(),
                MailProviderType.IMAP_SMTP,
                account.getProviderAccountId(),
                account.getEmailAddress(),
                account.getDisplayName()
        );
        providerRegistry.getRequired(MailProviderType.IMAP_SMTP)
                .updateMessage(new MessageRef(ref, item.getMailId(), item.getId(), item.getProviderMessageId()), update);
    }

    private MailboxItem requireOwnedItem(Long itemId) {
        Long userId = UserContext.requireUserId();
        MailboxItem item = mailboxMapper.selectById(itemId);
        if (item == null || !userId.equals(item.getUserId()) || Boolean.TRUE.equals(item.getDeletedFlag())) {
            throw new BusinessException(404, "邮箱条目不存在");
        }
        return item;
    }

    private String normalizeFolder(String folder) {
        return folder == null || folder.isBlank() ? "INBOX" : folder.trim().toUpperCase();
    }

    private boolean isNumeric(String str) {
        if (str == null || str.isBlank()) {
            return false;
        }
        try {
            Long.parseLong(str.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
