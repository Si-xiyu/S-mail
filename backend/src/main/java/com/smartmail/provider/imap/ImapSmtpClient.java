package com.smartmail.provider.imap;

import java.nio.file.Path;
import java.util.List;

public interface ImapSmtpClient {

    record RemoteFolderInfo(String remoteName, String localFolder, int messageCount, int unreadCount) {}

    record ConnectionTestResult(
            boolean imapOk,
            String imapMessage,
            boolean smtpOk,
            String smtpMessage,
            List<RemoteFolderInfo> folders
    ) {}

    record FolderFetchResult(
            String remoteFolderName,
            String localFolder,
            long uidValidity,
            long highestUid,
            int messageCount,
            int unreadCount,
            boolean resetOccurred,
            List<MimeContentParser.ParsedMimeMessage> messages
    ) {}

    record OutgoingAttachment(String filename, String mimeType, Path path) {}

    record SmtpOutgoingMessage(
            String fromAddress,
            String displayName,
            List<String> to,
            List<String> cc,
            List<String> bcc,
            String subject,
            String contentText,
            String contentHtml,
            String inReplyTo,
            String references,
            List<OutgoingAttachment> attachments
    ) {}

    ConnectionTestResult testConnection(ImapSmtpCredentials credentials);

    List<RemoteFolderInfo> discoverFolders(ImapSmtpCredentials credentials);

    FolderFetchResult fetchFolderIncremental(
            ImapSmtpCredentials credentials,
            String remoteFolderName,
            String localFolder,
            Long savedUidValidity,
            long savedLastUid,
            int initialLimit
    );

    String sendMessage(ImapSmtpCredentials credentials, SmtpOutgoingMessage outgoing);

    void updateFlags(
            ImapSmtpCredentials credentials,
            String remoteFolderName,
            long uid,
            Boolean read,
            Boolean starred,
            Boolean deleted
    );
}
