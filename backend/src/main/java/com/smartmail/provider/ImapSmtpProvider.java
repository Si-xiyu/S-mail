package com.smartmail.provider;

import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

@Component
class ImapSmtpProvider implements MailProvider {
    private final String domain;
    private final String imapHost;
    private final int imapPort;
    private final String smtpHost;
    private final int smtpPort;

    ImapSmtpProvider(@Value("${smartmail.project-mail.domain:}") String domain,
                     @Value("${smartmail.project-mail.imap-host:}") String imapHost,
                     @Value("${smartmail.project-mail.imap-port:993}") int imapPort,
                     @Value("${smartmail.project-mail.smtp-host:}") String smtpHost,
                     @Value("${smartmail.project-mail.smtp-port:465}") int smtpPort) {
        this.domain = domain;
        this.imapHost = imapHost;
        this.imapPort = imapPort;
        this.smtpHost = smtpHost;
        this.smtpPort = smtpPort;
    }

    public String type() { return "QQ"; }

    boolean permits(String type, String email) {
        if ("QQ".equals(type)) return email.endsWith("@qq.com");
        return "PROJECT".equals(type) && !domain.isBlank() && !imapHost.isBlank() && !smtpHost.isBlank()
                && email.endsWith("@" + domain.toLowerCase(java.util.Locale.ROOT));
    }

    void verify(Account account) throws Exception {
        try (var store = session("imaps").getStore("imaps")) {
            store.connect(imap(account), imapPort(account), account.email(), account.secret());
        }
        try (var transport = session("smtps").getTransport("smtps")) {
            transport.connect(smtp(account), smtpPort(account), account.email(), account.secret());
        }
    }

    public Batch sync(Account account, Set<String> newestCachedKeys) throws Exception {
        try (var store = session("imaps").getStore("imaps")) {
            store.connect(imap(account), imapPort(account), account.email(), account.secret());
            var folderNames = folders(store);
            var next = new LinkedHashMap<String, String>();
            var changes = new ArrayList<Change>();
            for (var entry : folderNames.entrySet()) {
                String group = entry.getKey();
                String previous = previousCursor(account.cursor(), group);
                next.put(group, syncFolder(entry.getValue(), group, previous, newestCachedKeys, changes));
            }
            return new Batch(next.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining(",")), changes);
        }
    }

    private String syncFolder(Folder folder, String group, String previous, Set<String> known,
                              List<Change> changes) throws Exception {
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
                String[] progress = previous.substring(generation.length() + 1).split(":", 2);
                last = Long.parseLong(progress[0]);
                floor = progress.length == 2 ? Long.parseLong(progress[1]) : last;
                long next = uids.getUIDNext();
                selected = next > 0 && next <= last + 1 ? new Message[0] :
                        uids.getMessagesByUID(last + 1, next > 0 ? next - 1 : UIDFolder.LASTUID);
            } else {
                int count = folder.getMessageCount();
                selected = count == 0 ? new Message[0] : folder.getMessages(Math.max(1, count - 9), count);
            }
            selected = Arrays.stream(selected).filter(msg -> msg != null && !msg.isExpunged())
                    .limit(10).toArray(Message[]::new);
            var profile = new FetchProfile();
            profile.add(UIDFolder.FetchProfileItem.UID);
            profile.add(FetchProfile.Item.FLAGS);
            profile.add(FetchProfile.Item.ENVELOPE);
            profile.add(FetchProfile.Item.SIZE);
            folder.fetch(selected, profile);
            for (Message msg : selected) {
                long uid = uids.getUID(msg);
                if (uid <= last) continue;
                String key = prefix + uid;
                changes.add(change(key, group, msg, !known.contains(key)));
                if (!resume && floor == 0) floor = uid;
                last = uid;
            }

            if (resume && floor > 1) floor = backfill(uids, folder, group, prefix, floor, known, profile, changes);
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
                    changes.add(old == null || old.isExpunged() || old.isSet(Flags.Flag.DELETED)
                            ? removed(key) : change(key, group, old, false));
                }
            }
            return generation + ":" + last + ":" + floor;
        } finally {
            folder.close(false);
        }
    }

    private long backfill(UIDFolder uids, Folder folder, String group, String prefix, long floor, Set<String> known,
                          FetchProfile profile, List<Change> changes) throws Exception {
        long lower = Math.max(1, floor - 1024);
        Message[] older = uids.getMessagesByUID(lower, floor - 1);
        var recent = Arrays.stream(older).filter(msg -> msg != null && !msg.isExpunged())
                .sorted(java.util.Comparator.comparingInt(Message::getMessageNumber).reversed())
                .limit(10).toArray(Message[]::new);
        folder.fetch(recent, profile);
        long next = recent.length == 10 ? floor : lower;
        for (Message msg : recent) {
            long uid = uids.getUID(msg);
            if (uid < lower || uid >= floor) continue;
            String key = prefix + uid;
            changes.add(change(key, group, msg, !known.contains(key)));
            next = Math.min(next, uid);
        }
        return next;
    }

    private Change change(String key, String group, Message msg, boolean fetchBody) throws Exception {
        if (msg.isSet(Flags.Flag.DELETED)) return removed(key);
        var received = msg.getReceivedDate();
        byte[] raw = null;
        if (fetchBody && msg.getSize() <= 10_000_000) {
            try (var input = ((IMAPMessage) msg).getMimeStream()) {
                raw = input.readNBytes(10_000_001);
                if (raw.length > 10_000_000) raw = null;
            }
        }
        return new Change(key, null, group, msg.isSet(Flags.Flag.SEEN), msg.isSet(Flags.Flag.FLAGGED),
                received == null ? Instant.now() : received.toInstant(), raw, false);
    }

    private Change removed(String key) {
        return new Change(key, null, null, false, false, null, null, true);
    }

    private LinkedHashMap<String, Folder> folders(jakarta.mail.Store store) throws Exception {
        var result = new LinkedHashMap<String, Folder>();
        result.put("INBOX", store.getFolder("INBOX"));
        for (Folder candidate : store.getDefaultFolder().list("*")) {
            if ((candidate.getType() & Folder.HOLDS_MESSAGES) == 0) continue;
            String localName = standardFolder(candidate);
            if (localName != null) result.putIfAbsent(localName, candidate);
        }
        return result;
    }

    private String generation(Folder folder, long validity) {
        return java.util.UUID.nameUUIDFromBytes(
                folder.getFullName().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ":" + validity;
    }

    public void updateFlags(Account account, String key, Boolean read, Boolean starred) throws Exception {
        try (var store = session("imaps").getStore("imaps")) {
            store.connect(imap(account), imapPort(account), account.email(), account.secret());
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
        jakarta.mail.Transport transport;
        try {
            transport = session("smtps").getTransport("smtps");
        } catch (Exception ex) {
            throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                    "SMTP 传输初始化失败，邮件未提交", ex);
        }
        try {
            try {
                transport.connect(smtp(account), smtpPort(account), account.email(), account.secret());
            } catch (Exception ex) {
                throw new MailSendException(MailSendException.Outcome.NOT_SUBMITTED,
                        "SMTP 连接或认证失败，邮件未提交", ex);
            }
            try {
                transport.sendMessage(message, message.getAllRecipients());
            } catch (Exception ex) {
                throw new MailSendException(MailSendException.Outcome.UNKNOWN,
                        "SMTP 提交失败或结果未知，请先检查发件箱", ex);
            }
            return new Submission(null, null);
        } finally {
            try { transport.close(); } catch (jakarta.mail.MessagingException ignored) { }
        }
    }

    private Session session(String protocol) {
        Properties props = new Properties();
        String key = "mail." + protocol + ".";
        props.setProperty(key + "ssl.checkserveridentity", "true");
        props.setProperty(key + "connectiontimeout", "5000");
        props.setProperty(key + "timeout", "10000");
        props.setProperty(key + "writetimeout", "10000");
        props.setProperty(key + "peek", "true");
        props.setProperty(key + "auth", "true");
        props.setProperty(key + "quitwait", "false");
        return Session.getInstance(props);
    }

    private String imap(Account a) { return "QQ".equals(a.provider()) ? "imap.qq.com" : imapHost; }
    private int imapPort(Account a) { return "QQ".equals(a.provider()) ? 993 : imapPort; }
    private String smtp(Account a) { return "QQ".equals(a.provider()) ? "smtp.qq.com" : smtpHost; }
    private int smtpPort(Account a) { return "QQ".equals(a.provider()) ? 465 : smtpPort; }
}
