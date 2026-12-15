package com.smartmail.provider;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.smtp.SMTPTransport;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
class ImapSmtpProvider implements MailProvider {
    private static final int MAX_BODY_BYTES = 10_000_000;

    private final ImapSmtpPreset presets;
    private final ImapSmtpConnectionFactory connections;

    ImapSmtpProvider(ImapSmtpPreset presets, ImapSmtpConnectionFactory connections) {
        this.presets = presets;
        this.connections = connections;
    }

    public String type() { return "QQ"; }

    ImapSmtpSettings resolve(AccountCredentials credentials) {
        return presets.resolve(credentials);
    }

    /**
     * Rows created before per-account settings existed resolve their previous
     * QQ/project defaults here, so no connection has to be recreated.
     */
    ImapSmtpSettings settings(MailProvider.Account account) {
        return account.settings() == null ? presets.legacy(account.provider(), account.email()) : account.settings();
    }

    ProviderConnectionTest test(ImapSmtpSettings settings, String email, String secret) {
        boolean imapOk = false;
        String imapMessage;
        List<ProviderConnectionTest.Folder> folders = List.of();
        try (Store store = connections.connectImap(settings, email, secret)) {
            folders = listFolders(store);
            imapOk = true;
            imapMessage = "IMAP 连接成功（发现 " + folders.size() + " 个邮件文件夹）";
        } catch (AuthenticationFailedException ex) {
            imapMessage = "IMAP 认证失败，请检查邮箱地址与授权码";
        } catch (Exception ex) {
            imapMessage = "IMAP 连接失败: " + safeMessage(ex);
        }

        boolean smtpOk = false;
        String smtpMessage;
        Transport transport = null;
        try {
            transport = connections.connectSmtp(settings, email, secret);
            boolean authRequired = !"PROJECT".equals(settings.preset());
            if (authRequired && transport instanceof SMTPTransport smtp && !smtp.supportsExtension("AUTH")) {
                // Connecting to an inbound-only SMTP endpoint does not prove the credentials can submit mail.
                smtpMessage = "SMTP 服务器未提供 AUTH 认证，无法验证发信授权码";
            } else {
                smtpOk = transport.isConnected();
                smtpMessage = smtpOk ? "SMTP 连接成功" : "SMTP 未建立连接";
            }
        } catch (AuthenticationFailedException ex) {
            smtpMessage = "SMTP 认证失败，请检查邮箱地址与授权码";
        } catch (Exception ex) {
            smtpMessage = "SMTP 连接失败: " + safeMessage(ex);
        } finally {
            closeQuietly(transport);
        }

        return new ProviderConnectionTest(imapOk && smtpOk, imapOk, imapMessage, smtpOk, smtpMessage,
                settings.preset(), settings.imapHost(), settings.imapPort(), settings.imapSecurity(),
                settings.smtpHost(), settings.smtpPort(), settings.smtpSecurity(), folders);
    }

    public Batch sync(Account account, Set<String> newestCachedKeys, Set<String> retryKeys) throws Exception {
        ImapSmtpSettings settings = settings(account);
        try (Store store = connections.connectImap(settings, account.email(), account.secret())) {
            var folderNames = folders(store);
            var next = new LinkedHashMap<String, String>();
            var changes = new ArrayList<Change>();
            for (var entry : folderNames.entrySet()) {
                String group = entry.getKey();
                String previous = previousCursor(account.cursor(), group);
                next.put(group, syncFolder(entry.getValue(), group, previous, newestCachedKeys, retryKeys, changes));
            }
            return new Batch(next.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining(",")), changes);
        }
    }

    private String syncFolder(Folder folder, String group, String previous, Set<String> known,
                              Set<String> retry, List<Change> changes) throws Exception {
        folder.open(Folder.READ_ONLY);
        try {
            UIDFolder uids = (UIDFolder) folder;
            long validity = uids.getUIDValidity();
            // Include the full folder path and UIDVALIDITY because UIDs are only unique within a folder generation.
            String generation = generation(folder, validity);
            String prefix = group + "/" + generation + ":";
            long last = 0;
            long floor = 0;
            Message[] selected;
            boolean resume = previous != null && previous.startsWith(generation + ":");
            if (resume) {
                try {
                    String[] progress = previous.substring(generation.length() + 1).split(":", 2);
                    last = Long.parseLong(progress[0]);
                    floor = progress.length == 2 ? Long.parseLong(progress[1]) : last;
                    long next = uids.getUIDNext();
                    selected = next > 0 && next <= last + 1 ? new Message[0] :
                            uids.getMessagesByUID(last + 1, next > 0 ? next - 1 : UIDFolder.LASTUID);
                } catch (RuntimeException ex) {
                    // A cursor written by an older/partial build is treated as a fresh folder scan.
                    resume = false;
                    last = 0;
                    floor = 0;
                    selected = initialMessages(folder);
                }
            } else {
                selected = initialMessages(folder);
            }
            selected = Arrays.stream(selected).filter(msg -> msg != null && !isExpunged(msg))
                    .limit(10).toArray(Message[]::new);
            var profile = profile();
            folder.fetch(selected, profile);
            for (Message msg : selected) {
                long uid;
                try {
                    uid = uids.getUID(msg);
                } catch (Exception ex) {
                    // Stop advancing the forward cursor so this UID is retried on the next sync.
                    break;
                }
                if (uid <= last) continue;
                String key = prefix + uid;
                try {
                    changes.add(change(key, group, msg, !known.contains(key)));
                } catch (Exception ex) {
                    // Envelope/flag failures still produce a retryable placeholder entry.
                    changes.add(placeholder(key, group));
                }
                if (!resume && floor == 0) floor = uid;
                last = uid;
            }

            if (resume && floor > 1) {
                floor = backfill(uids, folder, group, prefix, floor, known, retry, profile, changes);
            }
            var observed = known.stream().filter(key -> key.startsWith(group + "/")).toList();
            var current = observed.stream().filter(key -> key.startsWith(prefix)).toList();
            for (String key : observed) {
                if (!key.startsWith(prefix)) changes.add(removed(key));
            }
            if (!current.isEmpty()) {
                long[] oldUids = current.stream().mapToLong(key -> Long.parseLong(key.substring(prefix.length()))).toArray();
                Message[] oldMessages = uids.getMessagesByUID(oldUids);
                folder.fetch(Arrays.stream(oldMessages).filter(java.util.Objects::nonNull).toArray(Message[]::new), profile);
                for (int i = 0; i < oldMessages.length; i++) {
                    Message old = oldMessages[i];
                    String key = current.get(i);
                    try {
                        changes.add(old == null || isExpunged(old) || old.isSet(Flags.Flag.DELETED)
                                ? removed(key) : change(key, group, old, retry.contains(key)));
                    } catch (Exception ignored) {
                        // Keep the previous cached state when the remote flag lookup fails.
                    }
                }
            }
            return generation + ":" + last + ":" + floor;
        } finally {
            folder.close(false);
        }
    }

    private Message[] initialMessages(Folder folder) throws MessagingException {
        int count = folder.getMessageCount();
        return count == 0 ? new Message[0] : folder.getMessages(Math.max(1, count - 9), count);
    }

    private static FetchProfile profile() {
        var profile = new FetchProfile();
        profile.add(UIDFolder.FetchProfileItem.UID);
        profile.add(FetchProfile.Item.FLAGS);
        profile.add(FetchProfile.Item.ENVELOPE);
        profile.add(FetchProfile.Item.SIZE);
        return profile;
    }

    private long backfill(UIDFolder uids, Folder folder, String group, String prefix, long floor, Set<String> known,
                          Set<String> retry, FetchProfile profile, List<Change> changes) throws Exception {
        long lower = Math.max(1, floor - 1024);
        Message[] older = uids.getMessagesByUID(lower, floor - 1);
        var recent = Arrays.stream(older).filter(msg -> msg != null && !isExpunged(msg))
                .sorted(java.util.Comparator.comparingInt(Message::getMessageNumber).reversed())
                .limit(10).toArray(Message[]::new);
        folder.fetch(recent, profile);
        long next = recent.length == 10 ? floor : lower;
        boolean failed = false;
        for (Message msg : recent) {
            try {
                long uid = uids.getUID(msg);
                if (uid < lower || uid >= floor) continue;
                String key = prefix + uid;
                changes.add(change(key, group, msg, !known.contains(key) || retry.contains(key)));
                next = Math.min(next, uid);
            } catch (Exception ignored) {
                // Keep the same floor so the failed message is retried instead of being skipped.
                failed = true;
            }
        }
        return failed ? floor : next;
    }

    private Change change(String key, String group, Message msg, boolean fetchBody) throws Exception {
        if (msg.isSet(Flags.Flag.DELETED)) return removed(key);
        var received = msg.getReceivedDate();
        byte[] raw = null;
        boolean retryBody = false;
        if (fetchBody) {
            try {
                if (msg.getSize() <= MAX_BODY_BYTES) {
                    try (var input = ((IMAPMessage) msg).getMimeStream()) {
                        raw = input.readNBytes(MAX_BODY_BYTES + 1);
                        if (raw.length > MAX_BODY_BYTES) raw = null;
                    }
                }
            } catch (Exception ignored) {
                // A transient body failure is retried on the next sync instead of being treated as complete.
                retryBody = true;
            }
        }
        return new Change(key, null, group, msg.isSet(Flags.Flag.SEEN), msg.isSet(Flags.Flag.FLAGGED),
                received == null ? Instant.now() : received.toInstant(), raw, false, retryBody);
    }

    private Change placeholder(String key, String group) {
        return new Change(key, null, group, false, false, Instant.now(), null, false, true);
    }

    private static boolean isExpunged(Message msg) {
        try {
            return msg.isExpunged();
        } catch (Exception ex) {
            return false;
        }
    }

    private Change removed(String key) {
        return new Change(key, null, null, false, false, null, null, true);
    }

    private LinkedHashMap<String, Folder> folders(Store store) throws Exception {
        var result = new LinkedHashMap<String, Folder>();
        result.put("INBOX", store.getFolder("INBOX"));
        for (Folder candidate : store.getDefaultFolder().list("*")) {
            if ((candidate.getType() & Folder.HOLDS_MESSAGES) == 0) continue;
            String localName = standardFolder(candidate);
            if (localName != null) result.putIfAbsent(localName, candidate);
        }
        return result;
    }

    private List<ProviderConnectionTest.Folder> listFolders(Store store) throws Exception {
        var result = new ArrayList<ProviderConnectionTest.Folder>();
        var seen = new HashSet<String>();
        Folder inbox = store.getFolder("INBOX");
        addFolder(result, seen, inbox, "INBOX");
        for (Folder candidate : store.getDefaultFolder().list("*")) {
            if ((candidate.getType() & Folder.HOLDS_MESSAGES) == 0) continue;
            String local = standardFolder(candidate);
            addFolder(result, seen, candidate, local == null ? candidate.getFullName() : local);
        }
        return result;
    }

    private void addFolder(List<ProviderConnectionTest.Folder> result, Set<String> seen, Folder folder, String local) {
        String remote = folder.getFullName();
        if (!seen.add(remote)) return;
        result.add(new ProviderConnectionTest.Folder(remote, local, count(folder, false), count(folder, true)));
    }

    private int count(Folder folder, boolean unread) {
        try {
            int value = unread ? folder.getUnreadMessageCount() : folder.getMessageCount();
            return Math.max(value, 0);
        } catch (Exception ex) {
            return 0;
        }
    }

    private String generation(Folder folder, long validity) {
        return java.util.UUID.nameUUIDFromBytes(
                folder.getFullName().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ":" + validity;
    }

    public void updateFlags(Account account, String key, Boolean read, Boolean starred) throws Exception {
        ImapSmtpSettings settings = settings(account);
        try (Store store = connections.connectImap(settings, account.email(), account.secret())) {
            String group = key.substring(0, key.indexOf('/'));
            Folder folder = "INBOX".equals(group) ? store.getFolder("INBOX") : folders(store).get(group);
            if (folder == null) throw new jakarta.mail.FolderNotFoundException();
            folder.open(Folder.READ_WRITE);
            try {
                UIDFolder uids = (UIDFolder) folder;
                String prefix = group + "/" + generation(folder, uids.getUIDValidity()) + ":";
                if (!key.startsWith(prefix)) throw new jakarta.mail.MessageRemovedException();
                var message = uids.getMessageByUID(Long.parseLong(key.substring(prefix.length())));
                if (message == null || message.isExpunged()) throw new jakarta.mail.MessageRemovedException();
                if (read != null) message.setFlag(Flags.Flag.SEEN, read);
                if (starred != null) message.setFlag(Flags.Flag.FLAGGED, starred);
            } finally {
                folder.close(false);
            }
        }
    }

    private String standardFolder(Folder candidate) throws Exception {
        if (candidate instanceof IMAPFolder imapFolder) {
            for (String attribute : imapFolder.getAttributes()) {
                String special = switch (attribute.toUpperCase(Locale.ROOT)) {
                    case "\\SENT" -> "SENT";
                    case "\\TRASH" -> "TRASH";
                    case "\\JUNK" -> "JUNK";
                    case "\\DRAFTS" -> "DRAFTS";
                    case "\\ARCHIVE" -> "ARCHIVE";
                    default -> null;
                };
                if (special != null) return special;
            }
        }
        return switch (candidate.getName().toLowerCase(Locale.ROOT)) {
            case "sent", "sent messages", "sent items", "已发送" -> "SENT";
            case "trash", "deleted items", "已删除" -> "TRASH";
            case "junk", "spam", "垃圾邮件" -> "JUNK";
            case "drafts", "草稿箱" -> "DRAFTS";
            case "archive", "归档" -> "ARCHIVE";
            default -> null;
        };
    }

    private String previousCursor(String cursor, String group) {
        if (cursor == null) return null;
        String prefix = group + "=";
        return Arrays.stream(cursor.split(",")).filter(field -> field.startsWith(prefix)).findFirst()
                .map(field -> field.substring(prefix.length())).orElse(null);
    }

    public Submission send(Account account, MimeMessage message, String threadKey) throws Exception {
        ImapSmtpSettings settings = settings(account);
        Transport transport;
        try {
            transport = connections.connectSmtp(settings, account.email(), account.secret());
        } catch (Exception ex) {
            throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                    "SMTP 连接或认证失败，邮件未提交", ex);
        }
        try {
            try {
                transport.sendMessage(message, message.getAllRecipients());
            } catch (Exception ex) {
                throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                        "SMTP 提交失败或结果未知，请先检查发件箱", ex);
            }
            return new Submission(null, null);
        } finally {
            // A failed QUIT after the server accepted the message must not turn a success into an unknown result.
            closeQuietly(transport);
        }
    }

    private static void closeQuietly(Transport transport) {
        if (transport == null) return;
        try {
            transport.close();
        } catch (Exception ignored) {
            // Teardown errors are reported by the caller only when the operation itself failed.
        }
    }

    private static String safeMessage(Throwable ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }
}
