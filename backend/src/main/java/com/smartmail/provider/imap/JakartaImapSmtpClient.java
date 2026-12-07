package com.smartmail.provider.imap;

import com.smartmail.common.exception.BusinessException;
import jakarta.activation.DataHandler;
import jakarta.activation.FileDataSource;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

@Component
public class JakartaImapSmtpClient implements ImapSmtpClient {

    private static final Logger log = LoggerFactory.getLogger(JakartaImapSmtpClient.class);

    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public JakartaImapSmtpClient(
            @Value("${smartmail.sync.connection-timeout-ms:10000}") int connectTimeoutMs,
            @Value("${smartmail.sync.read-timeout-ms:20000}") int readTimeoutMs
    ) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
    }

    @Override
    public ConnectionTestResult testConnection(ImapSmtpCredentials credentials) {
        boolean imapOk = false;
        String imapMsg;
        List<RemoteFolderInfo> folders = List.of();
        try (Store store = connectImap(credentials)) {
            folders = listFolders(store);
            imapOk = true;
            imapMsg = "IMAP 连接成功（发现 " + folders.size() + " 个文件夹）";
        } catch (ImapAuthFailedException ex) {
            imapMsg = ex.getMessage();
        } catch (Exception ex) {
            imapMsg = "IMAP 连接失败: " + safeMessage(ex);
        }

        boolean smtpOk = false;
        String smtpMsg;
        try (Transport transport = connectSmtp(credentials)) {
            if (transport.isConnected()) {
                smtpOk = true;
                smtpMsg = "SMTP 连接成功";
            } else {
                smtpMsg = "SMTP 未建立连接";
            }
        } catch (ImapAuthFailedException ex) {
            smtpMsg = ex.getMessage();
        } catch (Exception ex) {
            smtpMsg = "SMTP 连接失败: " + safeMessage(ex);
        }

        return new ConnectionTestResult(imapOk, imapMsg, smtpOk, smtpMsg, folders);
    }

    @Override
    public List<RemoteFolderInfo> discoverFolders(ImapSmtpCredentials credentials) {
        try (Store store = connectImap(credentials)) {
            return listFolders(store);
        } catch (ImapAuthFailedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(502, "获取远端文件夹失败: " + safeMessage(ex));
        }
    }

    @Override
    public FolderFetchResult fetchFolderIncremental(
            ImapSmtpCredentials credentials,
            String remoteFolderName,
            String localFolder,
            Long savedUidValidity,
            long savedLastUid,
            int initialLimit
    ) {
        try (Store store = connectImap(credentials)) {
            Folder folder = store.getFolder(remoteFolderName);
            if (!folder.exists()) {
                throw new BusinessException(404, "远端文件夹不存在: " + remoteFolderName);
            }
            if ((folder.getType() & Folder.HOLDS_MESSAGES) == 0) {
                return new FolderFetchResult(remoteFolderName, localFolder, 0L, savedLastUid, 0, 0, false, List.of());
            }
            folder.open(Folder.READ_ONLY);
            try {
                if (!(folder instanceof UIDFolder uidFolder)) {
                    throw new BusinessException(502, "远端文件夹不支持 IMAP UID: " + remoteFolderName);
                }
                long uidValidity = uidFolder.getUIDValidity();
                int messageCount = folder.getMessageCount();
                int unreadCount = folder.getUnreadMessageCount();
                boolean resetOccurred = savedUidValidity != null && savedUidValidity != uidValidity;
                boolean initialSync = savedUidValidity == null || resetOccurred || savedLastUid <= 0;

                if (messageCount == 0) {
                    return new FolderFetchResult(remoteFolderName, localFolder, uidValidity, 0L,
                            0, 0, resetOccurred, List.of());
                }

                Message[] rawMessages;
                if (initialSync) {
                    int startIndex = Math.max(1, messageCount - Math.max(1, initialLimit) + 1);
                    rawMessages = folder.getMessages(startIndex, messageCount);
                } else {
                    rawMessages = uidFolder.getMessagesByUID(savedLastUid + 1, UIDFolder.LASTUID);
                }

                if (rawMessages.length > 0) {
                    FetchProfile fp = new FetchProfile();
                    fp.add(FetchProfile.Item.ENVELOPE);
                    fp.add(FetchProfile.Item.FLAGS);
                    fp.add(FetchProfile.Item.CONTENT_INFO);
                    fp.add(UIDFolder.FetchProfileItem.UID);
                    folder.fetch(rawMessages, fp);
                }

                List<MimeContentParser.ParsedMimeMessage> parsedList = new ArrayList<>();
                long highestUid = initialSync ? 0L : savedLastUid;

                for (Message msg : rawMessages) {
                    long uid = uidFolder.getUID(msg);
                    if (!initialSync && uid <= savedLastUid) {
                        continue;
                    }
                    if (uid > highestUid) {
                        highestUid = uid;
                    }
                    try {
                        parsedList.add(MimeContentParser.parse(msg, uid));
                    } catch (Exception parseEx) {
                        log.warn("Failed to parse MIME message uid={} in folder={}: {}",
                                uid, remoteFolderName, safeMessage(parseEx));
                    }
                }

                return new FolderFetchResult(
                        remoteFolderName,
                        localFolder,
                        uidValidity,
                        highestUid,
                        messageCount,
                        unreadCount,
                        resetOccurred,
                        parsedList
                );
            } finally {
                if (folder.isOpen()) {
                    folder.close(false);
                }
            }
        } catch (ImapAuthFailedException ex) {
            throw ex;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(502, "IMAP 同步文件夹 [" + remoteFolderName + "] 失败: " + safeMessage(ex));
        }
    }

    @Override
    public String sendMessage(ImapSmtpCredentials credentials, SmtpOutgoingMessage outgoing) {
        String customMessageId = "<sm-" + UUID.randomUUID() + "@" + extractDomain(credentials.emailAddress()) + ">";
        Session session = Session.getInstance(buildSmtpProperties(credentials));
        try {
            MimeMessage message = new MimeMessage(session) {
                @Override
                protected void updateMessageID() throws MessagingException {
                    setHeader("Message-ID", customMessageId);
                }
            };
            String fromName = outgoing.displayName() != null && !outgoing.displayName().isBlank()
                    ? outgoing.displayName().trim()
                    : null;
            message.setFrom(fromName != null
                    ? new InternetAddress(outgoing.fromAddress(), fromName, StandardCharsets.UTF_8.name())
                    : new InternetAddress(outgoing.fromAddress()));
            addRecipients(message, Message.RecipientType.TO, outgoing.to());
            addRecipients(message, Message.RecipientType.CC, outgoing.cc());
            addRecipients(message, Message.RecipientType.BCC, outgoing.bcc());
            message.setSubject(outgoing.subject(), StandardCharsets.UTF_8.name());
            message.setSentDate(new java.util.Date());
            if (outgoing.inReplyTo() != null && !outgoing.inReplyTo().isBlank()) {
                message.setHeader("In-Reply-To", outgoing.inReplyTo());
            }
            if (outgoing.references() != null && !outgoing.references().isBlank()) {
                message.setHeader("References", outgoing.references());
            }

            boolean hasHtml = outgoing.contentHtml() != null && !outgoing.contentHtml().isBlank();
            boolean hasAttachments = outgoing.attachments() != null && !outgoing.attachments().isEmpty();

            if (!hasAttachments && !hasHtml) {
                message.setText(outgoing.contentText() == null ? "" : outgoing.contentText(), StandardCharsets.UTF_8.name());
            } else if (!hasAttachments) {
                MimeMultipart alt = new MimeMultipart("alternative");
                MimeBodyPart textPart = new MimeBodyPart();
                textPart.setText(outgoing.contentText() == null ? "" : outgoing.contentText(), StandardCharsets.UTF_8.name());
                alt.addBodyPart(textPart);
                MimeBodyPart htmlPart = new MimeBodyPart();
                htmlPart.setContent(outgoing.contentHtml(), "text/html; charset=UTF-8");
                alt.addBodyPart(htmlPart);
                message.setContent(alt);
            } else {
                MimeMultipart mixed = new MimeMultipart("mixed");
                MimeBodyPart bodyContainer = new MimeBodyPart();
                if (hasHtml) {
                    MimeMultipart alt = new MimeMultipart("alternative");
                    MimeBodyPart textPart = new MimeBodyPart();
                    textPart.setText(outgoing.contentText() == null ? "" : outgoing.contentText(), StandardCharsets.UTF_8.name());
                    alt.addBodyPart(textPart);
                    MimeBodyPart htmlPart = new MimeBodyPart();
                    htmlPart.setContent(outgoing.contentHtml(), "text/html; charset=UTF-8");
                    alt.addBodyPart(htmlPart);
                    bodyContainer.setContent(alt);
                } else {
                    bodyContainer.setText(outgoing.contentText() == null ? "" : outgoing.contentText(), StandardCharsets.UTF_8.name());
                }
                mixed.addBodyPart(bodyContainer);

                for (OutgoingAttachment att : outgoing.attachments()) {
                    if (att.path() == null || !Files.exists(att.path())) {
                        continue;
                    }
                    MimeBodyPart attPart = new MimeBodyPart();
                    attPart.setDataHandler(new DataHandler(new FileDataSource(att.path().toFile())));
                    attPart.setFileName(MimeUtility.encodeText(att.filename(), StandardCharsets.UTF_8.name(), "B"));
                    mixed.addBodyPart(attPart);
                }
                message.setContent(mixed);
            }

            message.saveChanges();
            try (Transport transport = connectSmtp(credentials)) {
                transport.sendMessage(message, message.getAllRecipients());
            }
            return customMessageId;
        } catch (ImapAuthFailedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(502, "SMTP 发信失败: " + safeMessage(ex));
        }
    }

    @Override
    public void updateFlags(
            ImapSmtpCredentials credentials,
            String remoteFolderName,
            long uid,
            Boolean read,
            Boolean starred,
            Boolean deleted
    ) {
        if (remoteFolderName == null || remoteFolderName.isBlank() || uid <= 0) {
            return;
        }
        try (Store store = connectImap(credentials)) {
            Folder folder = store.getFolder(remoteFolderName);
            if (!folder.exists()) {
                return;
            }
            folder.open(Folder.READ_WRITE);
            try {
                if (folder instanceof UIDFolder uidFolder) {
                    Message msg = uidFolder.getMessageByUID(uid);
                    if (msg == null) {
                        return;
                    }
                    if (read != null) {
                        msg.setFlag(Flags.Flag.SEEN, read);
                    }
                    if (starred != null) {
                        msg.setFlag(Flags.Flag.FLAGGED, starred);
                    }
                    if (Boolean.TRUE.equals(deleted)) {
                        msg.setFlag(Flags.Flag.DELETED, true);
                    }
                }
            } finally {
                if (folder.isOpen()) {
                    folder.close(Boolean.TRUE.equals(deleted));
                }
            }
        } catch (Exception ex) {
            log.warn("Best-effort IMAP flag update failed for folder={} uid={}: {}",
                    remoteFolderName, uid, safeMessage(ex));
        }
    }

    private Store connectImap(ImapSmtpCredentials credentials) {
        Properties props = buildImapProperties(credentials);
        String protocol = "SSL".equalsIgnoreCase(credentials.imapSecurity()) ? "imaps" : "imap";
        try {
            Session session = Session.getInstance(props);
            Store store = session.getStore(protocol);
            store.connect(credentials.imapHost(), credentials.imapPort(),
                    credentials.username(), credentials.authCode());
            return store;
        } catch (AuthenticationFailedException ex) {
            throw new ImapAuthFailedException("IMAP 认证失败，请检查邮箱地址与授权码是否有效", ex);
        } catch (MessagingException ex) {
            throw new BusinessException(502, "无法连接 IMAP 服务器: " + safeMessage(ex));
        }
    }

    private Transport connectSmtp(ImapSmtpCredentials credentials) {
        Properties props = buildSmtpProperties(credentials);
        String protocol = "SSL".equalsIgnoreCase(credentials.smtpSecurity()) ? "smtps" : "smtp";
        try {
            Session session = Session.getInstance(props);
            Transport transport = session.getTransport(protocol);
            transport.connect(credentials.smtpHost(), credentials.smtpPort(),
                    credentials.username(), credentials.authCode());
            return transport;
        } catch (AuthenticationFailedException ex) {
            throw new ImapAuthFailedException("SMTP 认证失败，请检查邮箱地址与授权码是否有效", ex);
        } catch (MessagingException ex) {
            throw new BusinessException(502, "无法连接 SMTP 服务器: " + safeMessage(ex));
        }
    }

    private Properties buildImapProperties(ImapSmtpCredentials credentials) {
        Properties props = new Properties();
        String timeout = String.valueOf(connectTimeoutMs);
        String readTimeout = String.valueOf(readTimeoutMs);
        boolean ssl = "SSL".equalsIgnoreCase(credentials.imapSecurity());
        String prefix = ssl ? "mail.imaps." : "mail.imap.";
        props.put("mail.store.protocol", ssl ? "imaps" : "imap");
        props.put(prefix + "host", credentials.imapHost());
        props.put(prefix + "port", String.valueOf(credentials.imapPort()));
        props.put(prefix + "connectiontimeout", timeout);
        props.put(prefix + "timeout", readTimeout);
        props.put(prefix + "writetimeout", readTimeout);
        if (ssl) {
            props.put("mail.imaps.ssl.enable", "true");
            props.put("mail.imaps.ssl.checkserveridentity", "true");
        } else if ("STARTTLS".equalsIgnoreCase(credentials.imapSecurity())) {
            props.put("mail.imap.starttls.enable", "true");
            props.put("mail.imap.starttls.required", "true");
        }
        return props;
    }

    private Properties buildSmtpProperties(ImapSmtpCredentials credentials) {
        Properties props = new Properties();
        String timeout = String.valueOf(connectTimeoutMs);
        String readTimeout = String.valueOf(readTimeoutMs);
        boolean ssl = "SSL".equalsIgnoreCase(credentials.smtpSecurity());
        String prefix = ssl ? "mail.smtps." : "mail.smtp.";
        props.put("mail.transport.protocol", ssl ? "smtps" : "smtp");
        props.put(prefix + "host", credentials.smtpHost());
        props.put(prefix + "port", String.valueOf(credentials.smtpPort()));
        props.put(prefix + "auth", "true");
        props.put(prefix + "connectiontimeout", timeout);
        props.put(prefix + "timeout", readTimeout);
        props.put(prefix + "writetimeout", readTimeout);
        if (ssl) {
            props.put("mail.smtps.ssl.enable", "true");
            props.put("mail.smtps.ssl.checkserveridentity", "true");
        } else if ("STARTTLS".equalsIgnoreCase(credentials.smtpSecurity())) {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
        }
        return props;
    }

    private List<RemoteFolderInfo> listFolders(Store store) throws MessagingException {
        Folder defaultFolder = store.getDefaultFolder();
        Folder[] rawFolders = defaultFolder.list("*");
        List<RemoteFolderInfo> result = new ArrayList<>();
        for (Folder f : rawFolders) {
            if ((f.getType() & Folder.HOLDS_MESSAGES) == 0) {
                continue;
            }
            String fullName = f.getFullName();
            String mapped = mapRemoteToLocalFolder(fullName);
            if (mapped == null) {
                continue;
            }
            int total = safeCount(() -> f.getMessageCount());
            int unread = safeCount(() -> f.getUnreadMessageCount());
            result.add(new RemoteFolderInfo(fullName, mapped, total, unread));
        }
        return result;
    }

    public static String mapRemoteToLocalFolder(String remoteName) {
        if (remoteName == null || remoteName.isBlank()) {
            return null;
        }
        String lower = remoteName.trim().toLowerCase(Locale.ROOT);
        String leaf = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;
        if ("inbox".equals(lower) || "inbox".equals(leaf)) {
            return "INBOX";
        }
        if ("sent messages".equals(leaf) || "sent".equals(leaf) || "sent items".equals(leaf) || "已发送".equals(leaf)) {
            return "SENT";
        }
        if ("drafts".equals(leaf) || "draft".equals(leaf) || "草稿箱".equals(leaf)) {
            return "DRAFTS";
        }
        if ("deleted messages".equals(leaf) || "trash".equals(leaf) || "deleted items".equals(leaf) || "已删除".equals(leaf)) {
            return "TRASH";
        }
        if ("junk".equals(leaf) || "spam".equals(leaf) || "垃圾邮件".equals(leaf)) {
            return "JUNK";
        }
        return null;
    }

    private int safeCount(ThrowingIntSupplier supplier) {
        try {
            return Math.max(0, supplier.getAsInt());
        } catch (Exception ex) {
            return 0;
        }
    }

    private void addRecipients(MimeMessage message, Message.RecipientType type, List<String> emails)
            throws MessagingException {
        if (emails == null || emails.isEmpty()) {
            return;
        }
        InternetAddress[] addresses = new InternetAddress[emails.size()];
        for (int i = 0; i < emails.size(); i++) {
            addresses[i] = new InternetAddress(emails.get(i));
        }
        message.addRecipients(type, addresses);
    }

    private String extractDomain(String email) {
        int at = email == null ? -1 : email.indexOf('@');
        return at >= 0 && at + 1 < email.length() ? email.substring(at + 1) : "smartmail.local";
    }

    private String safeMessage(Throwable ex) {
        String msg = ex.getMessage();
        return msg == null || msg.isBlank() ? ex.getClass().getSimpleName() : msg;
    }

    @FunctionalInterface
    private interface ThrowingIntSupplier {
        int getAsInt() throws MessagingException;
    }
}
