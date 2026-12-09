package com.smartmail.mailbox.service;

import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.dto.MailboxTreeAccount;
import com.smartmail.mailbox.dto.MailboxTreeFolder;
import com.smartmail.mailbox.dto.MailboxTreeResponse;
import com.smartmail.mailbox.mapper.MailboxTreeRepository;
import com.smartmail.mailbox.mapper.MailboxTreeRepository.AccountRow;
import com.smartmail.mailbox.mapper.MailboxTreeRepository.FolderCount;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds the Core left-pane tree: every connected account, its six standard folders
 * (always present, even when empty) and any non-standard folders that contain mail.
 * Folder keys reuse the existing {@code mailbox_item.folder} values instead of
 * introducing a second folder enum.
 */
@Service
public class MailboxTreeService {
    private static final String KIND_STANDARD = "standard";
    private static final String KIND_OTHER = "other";

    /** Fixed order and Chinese labels required by the Core information architecture. */
    private static final List<StandardFolder> STANDARD_FOLDERS = List.of(
            new StandardFolder("INBOX", "收件箱"),
            new StandardFolder("DRAFTS", "草稿"),
            new StandardFolder("SENT", "已发送"),
            new StandardFolder("TRASH", "已删除"),
            new StandardFolder("JUNK", "垃圾邮件"),
            new StandardFolder("ARCHIVE", "存档")
    );

    private final MailboxTreeRepository repository;

    public MailboxTreeService(MailboxTreeRepository repository) {
        this.repository = repository;
    }

    public MailboxTreeResponse tree() {
        long userId = UserContext.requireUserId();
        Map<Long, Map<String, FolderCount>> countsByAccount = new HashMap<>();
        for (FolderCount count : repository.countFolders(userId)) {
            countsByAccount.computeIfAbsent(count.accountId(), ignored -> new LinkedHashMap<>())
                    .put(count.folder(), count);
        }

        List<MailboxTreeAccount> accounts = new ArrayList<>();
        for (AccountRow account : repository.listAccounts(userId)) {
            Map<String, FolderCount> counts = countsByAccount.getOrDefault(account.accountId(), Map.of());
            List<MailboxTreeFolder> folders = new ArrayList<>();
            long accountUnread = 0;

            for (StandardFolder standard : STANDARD_FOLDERS) {
                FolderCount count = counts.get(standard.key());
                long total = count == null ? 0 : count.total();
                long unread = count == null ? 0 : count.unread();
                folders.add(new MailboxTreeFolder(standard.key(), standard.label(), KIND_STANDARD, total, unread));
                accountUnread += unread;
            }

            // A grouped row only exists when at least one visible item is in that folder,
            // so empty non-standard folders are naturally omitted. Sort by key for a
            // stable tree across requests.
            List<Map.Entry<String, FolderCount>> others = counts.entrySet().stream()
                    .filter(entry -> !isStandard(entry.getKey()))
                    .sorted(Map.Entry.comparingByKey())
                    .toList();
            for (Map.Entry<String, FolderCount> other : others) {
                FolderCount count = other.getValue();
                folders.add(new MailboxTreeFolder(other.getKey(), other.getKey(), KIND_OTHER, count.total(), count.unread()));
                accountUnread += count.unread();
            }

            accounts.add(new MailboxTreeAccount(
                    account.accountId(),
                    account.email(),
                    providerKind(account.provider()),
                    displayName(account),
                    accountUnread,
                    List.copyOf(folders)));
        }
        return new MailboxTreeResponse(List.copyOf(accounts));
    }

    private static boolean isStandard(String key) {
        for (StandardFolder folder : STANDARD_FOLDERS) {
            if (folder.key().equals(key)) return true;
        }
        return false;
    }

    private static String providerKind(String provider) {
        String normalized = normalize(provider);
        if ("GMAIL".equals(normalized) || "NATIVE".equals(normalized)) {
            return normalized;
        }
        return "IMAP";
    }

    private static String displayName(AccountRow account) {
        String provider = normalize(account.provider());
        String preset = normalize(account.preset());
        if ("NATIVE".equals(provider)) {
            return hasText(account.displayName()) ? account.displayName().trim() : "原生邮箱";
        }
        if ("GMAIL".equals(provider)) return "Gmail";
        if ("QQ".equals(provider) || "QQ".equals(preset)) return "QQ 邮箱";
        if ("PROJECT".equals(provider) || "PROJECT".equals(preset)) return "项目邮箱";
        if ("CUSTOM".equals(provider) || "CUSTOM".equals(preset)) return "IMAP / SMTP";
        return hasText(provider) ? provider : "IMAP / SMTP";
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record StandardFolder(String key, String label) {
    }
}
