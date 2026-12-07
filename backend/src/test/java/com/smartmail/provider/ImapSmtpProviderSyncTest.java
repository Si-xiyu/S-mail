package com.smartmail.provider;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.eclipse.angus.mail.smtp.SMTPTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class ImapSmtpProviderSyncTest {
    private static final String RAW = """
            From: sender@example.net
            To: me@example.net
            Subject: Sync regression
            Message-ID: <sync-1@example.net>
            MIME-Version: 1.0
            Content-Type: text/plain; charset=UTF-8

            Body.
            """;
    private static final ImapSmtpSettings SETTINGS = new ImapSmtpSettings(
            "CUSTOM", "imap.example.net", 993, "SSL", "smtp.example.net", 465, "SSL");

    private ImapSmtpConnectionFactory connections;
    private ImapSmtpProvider provider;

    @BeforeEach
    void setUp() {
        connections = mock(ImapSmtpConnectionFactory.class);
        provider = new ImapSmtpProvider(new ImapSmtpPreset("", "", 993, "SSL", "", 465, "SSL"), connections);
    }

    @Test
    void uidValidityChangeRemovesOldGenerationKeysAndImportsTheNewOne() throws Exception {
        var first = fixture(100, 11, RAW);
        var second = fixture(200, 5, RAW);
        when(connections.connectImap(any(), any(), any())).thenReturn(first.store(), second.store());

        var initial = provider.sync(account(null), Set.of());
        String oldKey = initial.changes().get(0).key();
        assertThat(oldKey).startsWith("INBOX/").contains(":100:11");

        var next = provider.sync(account(initial.cursor()), Set.of(oldKey));

        assertThat(next.changes()).anySatisfy(change -> {
            assertThat(change.key()).isEqualTo(oldKey);
            assertThat(change.removed()).isTrue();
        });
        assertThat(next.changes()).anySatisfy(change -> {
            assertThat(change.removed()).isFalse();
            assertThat(change.folder()).isEqualTo("INBOX");
            assertThat(change.key()).startsWith("INBOX/").contains(":200:5");
            assertThat(change.key()).isNotEqualTo(oldKey);
        });
        assertThat(next.cursor()).doesNotContain(":100:");
        assertThat(next.cursor()).contains(":200:");
    }

    @Test
    void repeatedSyncDoesNotRefetchAnAlreadyCachedNewestUid() throws Exception {
        var fixture = fixture(100, 11, RAW);
        when(connections.connectImap(any(), any(), any())).thenReturn(fixture.store());

        var initial = provider.sync(account(null), Set.of());
        String key = initial.changes().get(0).key();
        assertThat(initial.changes().get(0).mime()).isNotEmpty();

        var repeated = provider.sync(account(initial.cursor()), Set.of(key));

        assertThat(repeated.changes()).singleElement().satisfies(change -> {
            assertThat(change.key()).isEqualTo(key);
            assertThat(change.removed()).isFalse();
            assertThat(change.mime()).isNull();
        });
    }

    @Test
    void unreadableMimeStreamStillProducesAChangeInsteadOfSkippingTheMail() throws Exception {
        var fixture = fixture(100, 11, RAW);
        when(fixture.message().getMimeStream()).thenThrow(new MessagingException("malformed MIME stream"));
        when(connections.connectImap(any(), any(), any())).thenReturn(fixture.store());

        var batch = provider.sync(account(null), Set.of());

        assertThat(batch.changes()).singleElement().satisfies(change -> {
            assertThat(change.removed()).isFalse();
            assertThat(change.folder()).isEqualTo("INBOX");
            assertThat(change.mime()).isNull();
        });
    }

    @Test
    void staleOrCorruptCursorFallsBackToAnInitialScan() throws Exception {
        var fixture = fixture(100, 11, RAW);
        when(connections.connectImap(any(), any(), any())).thenReturn(fixture.store());

        var batch = provider.sync(account("INBOX/corrupt-cursor:not-a-number"), Set.of());

        assertThat(batch.changes()).singleElement().satisfies(change -> {
            assertThat(change.key()).contains(":100:11");
            assertThat(change.mime()).isNotEmpty();
        });
    }

    @Test
    void backfillAdvancesTenAtATimeWithoutSkippingOlderMail() throws Exception {
        int total = 25;
        Map<Long, IMAPMessage> byUid = new HashMap<>();
        for (long uid = 1; uid <= total; uid++) {
            IMAPMessage message = mock(IMAPMessage.class);
            when(message.getMessageNumber()).thenReturn((int) uid);
            when(message.isExpunged()).thenReturn(false);
            when(message.isSet(any(Flags.Flag.class))).thenReturn(false);
            when(message.getReceivedDate()).thenReturn(Date.from(Instant.parse("2026-12-07T08:00:00Z")));
            when(message.getSize()).thenReturn(RAW.length());
            when(message.getMimeStream()).thenAnswer(inv -> new ByteArrayInputStream(RAW.getBytes(StandardCharsets.UTF_8)));
            byUid.put(uid, message);
        }
        Store store = mock(Store.class);
        Folder folder = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
        Folder root = mock(Folder.class);
        UIDFolder uids = (UIDFolder) folder;
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(store.getDefaultFolder()).thenReturn(root);
        when(root.list("*")).thenReturn(new Folder[0]);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getMessageCount()).thenReturn(total);
        when(folder.getMessages(16, 25)).thenReturn(Arrays.copyOfRange(
                byUid.values().toArray(new Message[0]), 15, 25));
        when(uids.getUIDValidity()).thenReturn(100L);
        when(uids.getUIDNext()).thenReturn(26L);
        when(uids.getUID(any(Message.class))).thenAnswer(inv -> (long) ((Message) inv.getArgument(0)).getMessageNumber());
        when(uids.getMessagesByUID(anyLong(), anyLong())).thenAnswer(inv -> {
            long lower = inv.getArgument(0);
            long upper = inv.getArgument(1);
            return byUid.entrySet().stream().filter(e -> e.getKey() >= lower && e.getKey() <= upper)
                    .map(Map.Entry::getValue).toArray(Message[]::new);
        });
        when(uids.getMessagesByUID(any(long[].class))).thenAnswer(inv -> {
            long[] keys = inv.getArgument(0);
            return Arrays.stream(keys).mapToObj(byUid::get).toArray(Message[]::new);
        });
        when(connections.connectImap(any(), any(), any())).thenReturn(store);

        var first = provider.sync(account(null), Set.of());
        assertThat(first.cursor()).endsWith(":25:16");
        var second = provider.sync(account(first.cursor()), Set.of());
        assertThat(second.cursor()).endsWith(":25:6");
        var third = provider.sync(account(second.cursor()), Set.of());
        assertThat(third.cursor()).endsWith(":25:1");
        var fourth = provider.sync(account(third.cursor()), Set.of());
        assertThat(fourth.cursor()).endsWith(":25:1");
    }

    @Test
    void forwardCursorStopsAtAnUnresolvedUidInsteadOfSkippingAhead() throws Exception {
        Store store = mock(Store.class);
        Folder folder = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
        Folder root = mock(Folder.class);
        IMAPMessage first = mock(IMAPMessage.class);
        IMAPMessage second = mock(IMAPMessage.class);
        UIDFolder uids = (UIDFolder) folder;
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(store.getDefaultFolder()).thenReturn(root);
        when(root.list("*")).thenReturn(new Folder[0]);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getMessageCount()).thenReturn(2);
        when(folder.getMessages(1, 2)).thenReturn(new Message[]{first, second});
        when(uids.getUIDValidity()).thenReturn(100L);
        when(uids.getUIDNext()).thenReturn(13L);
        when(uids.getUID(first)).thenThrow(new MessagingException("uid lookup failed"));
        when(uids.getUID(second)).thenReturn(12L);
        when(first.isExpunged()).thenReturn(false);
        when(second.isExpunged()).thenReturn(false);
        when(connections.connectImap(any(), any(), any())).thenReturn(store);

        var batch = provider.sync(account(null), Set.of());

        assertThat(batch.changes()).isEmpty();
        assertThat(batch.cursor()).endsWith(":0:0");
    }

    @Test
    void failedMetadataRefreshDoesNotResetCachedFlags() throws Exception {
        var fixture = fixture(100, 11, RAW);
        when(fixture.message().getReceivedDate()).thenThrow(new MessagingException("metadata failed"));
        when(connections.connectImap(any(), any(), any())).thenReturn(fixture.store());
        String generation = UUID.nameUUIDFromBytes("INBOX".getBytes(StandardCharsets.UTF_8)) + ":100";
        String key = "INBOX/" + generation + ":11";

        var batch = provider.sync(account("INBOX=" + generation + ":11:11"), Set.of(key));

        assertThat(batch.changes()).isEmpty();
    }

    @Test
    void successfulSmtpSubmissionIsNotLostWhenQuitFails() throws Exception {
        Transport transport = mock(Transport.class);
        doThrow(new MessagingException("quit failed")).when(transport).close();
        when(connections.connectSmtp(any(), any(), any())).thenReturn(transport);
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress("me@example.net"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress("to@example.net"));
        message.setSubject("Test");
        message.setText("Body");

        var submitted = provider.send(account(null), message, null);

        assertThat(submitted.key()).isNull();
    }

    @Test
    void connectionTestRejectsAnSmtpEndpointWithoutAuth() throws Exception {
        when(connections.connectImap(any(), any(), any())).thenThrow(new MessagingException("imap down"));
        SMTPTransport smtp = mock(SMTPTransport.class);
        when(smtp.isConnected()).thenReturn(true);
        when(smtp.supportsExtension("AUTH")).thenReturn(false);
        when(connections.connectSmtp(any(), any(), any())).thenReturn(smtp);

        var result = provider.test(SETTINGS, "me@example.net", "secret");

        assertThat(result.smtpOk()).isFalse();
        assertThat(result.smtpMessage()).contains("AUTH");
    }

    @Test
    void retryKeysRefetchKnownUidAfterTheCursorAdvanced() throws Exception {
        var fixture = fixture(100, 11, RAW);
        when(fixture.message().getMimeStream())
                .thenThrow(new MessagingException("transient body failure"))
                .thenReturn(new ByteArrayInputStream(RAW.getBytes(StandardCharsets.UTF_8)));
        when(connections.connectImap(any(), any(), any())).thenReturn(fixture.store());

        var first = provider.sync(account(null), Set.of());
        assertThat(first.changes()).singleElement().satisfies(change -> assertThat(change.retryBody()).isTrue());
        String key = first.changes().get(0).key();

        var retried = provider.sync(account(first.cursor()), Set.of(key), Set.of(key));

        assertThat(retried.changes()).singleElement().satisfies(change -> {
            assertThat(change.key()).isEqualTo(key);
            assertThat(change.retryBody()).isFalse();
            assertThat(change.mime()).isNotEmpty();
        });
    }

    @Test
    void failedBackfillMessageKeepsTheFloorForRetry() throws Exception {
        int total = 15;
        Map<Long, IMAPMessage> byUid = new HashMap<>();
        for (long uid = 1; uid <= total; uid++) {
            IMAPMessage message = mock(IMAPMessage.class);
            when(message.getMessageNumber()).thenReturn((int) uid);
            when(message.isExpunged()).thenReturn(false);
            when(message.isSet(any(Flags.Flag.class))).thenReturn(false);
            when(message.getReceivedDate()).thenReturn(Date.from(Instant.parse("2026-12-07T08:00:00Z")));
            when(message.getSize()).thenReturn(RAW.length());
            when(message.getMimeStream()).thenAnswer(inv -> new ByteArrayInputStream(RAW.getBytes(StandardCharsets.UTF_8)));
            byUid.put(uid, message);
        }
        doThrow(new MessagingException("metadata failed")).when(byUid.get(3L)).getReceivedDate();
        Store store = mock(Store.class);
        Folder folder = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
        Folder root = mock(Folder.class);
        UIDFolder uids = (UIDFolder) folder;
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(store.getDefaultFolder()).thenReturn(root);
        when(root.list("*")).thenReturn(new Folder[0]);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getMessageCount()).thenReturn(total);
        when(folder.getMessages(6, 15)).thenReturn(Arrays.copyOfRange(
                byUid.values().toArray(new Message[0]), 5, 15));
        when(uids.getUIDValidity()).thenReturn(100L);
        when(uids.getUIDNext()).thenReturn(16L);
        when(uids.getUID(any(Message.class))).thenAnswer(inv -> (long) ((Message) inv.getArgument(0)).getMessageNumber());
        when(uids.getMessagesByUID(anyLong(), anyLong())).thenAnswer(inv -> {
            long lower = inv.getArgument(0);
            long upper = inv.getArgument(1);
            return byUid.entrySet().stream().filter(e -> e.getKey() >= lower && e.getKey() <= upper)
                    .map(Map.Entry::getValue).toArray(Message[]::new);
        });
        when(uids.getMessagesByUID(any(long[].class))).thenAnswer(inv -> {
            long[] keys = inv.getArgument(0);
            return Arrays.stream(keys).mapToObj(byUid::get).toArray(Message[]::new);
        });
        when(connections.connectImap(any(), any(), any())).thenReturn(store);

        var first = provider.sync(account(null), Set.of());
        assertThat(first.cursor()).endsWith(":15:6");
        var second = provider.sync(account(first.cursor()), Set.of());
        assertThat(second.cursor()).endsWith(":15:6");

        doReturn(Date.from(Instant.parse("2026-12-07T08:00:00Z"))).when(byUid.get(3L)).getReceivedDate();
        var third = provider.sync(account(second.cursor()), Set.of());
        assertThat(third.cursor()).endsWith(":15:1");
    }

    private Fixture fixture(long uidValidity, long uid, String raw) throws Exception {
        Store store = mock(Store.class);
        Folder folder = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
        Folder root = mock(Folder.class);
        IMAPMessage message = mock(IMAPMessage.class);
        UIDFolder uids = (UIDFolder) folder;

        when(store.getFolder("INBOX")).thenReturn(folder);
        when(store.getDefaultFolder()).thenReturn(root);
        when(root.list("*")).thenReturn(new Folder[0]);
        when(folder.getFullName()).thenReturn("INBOX");
        when(folder.getType()).thenReturn(Folder.HOLDS_MESSAGES);
        when(folder.getMessageCount()).thenReturn(1);
        when(folder.getMessages(1, 1)).thenReturn(new Message[]{message});
        when(uids.getUIDValidity()).thenReturn(uidValidity);
        when(uids.getUIDNext()).thenReturn(uid + 1);
        when(uids.getUID(message)).thenReturn(uid);
        when(uids.getMessagesByUID(anyLong(), anyLong())).thenReturn(new Message[0]);
        when(uids.getMessagesByUID(any(long[].class))).thenReturn(new Message[]{message});
        when(message.getMessageNumber()).thenReturn(1);
        when(message.isExpunged()).thenReturn(false);
        when(message.isSet(any(Flags.Flag.class))).thenReturn(false);
        when(message.getReceivedDate()).thenReturn(Date.from(Instant.parse("2026-12-07T08:00:00Z")));
        when(message.getSize()).thenReturn(raw.length());
        when(message.getMimeStream()).thenReturn(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
        return new Fixture(store, folder, message);
    }

    private MailProvider.Account account(String cursor) {
        return new MailProvider.Account(1, 1, "CUSTOM", "me@example.net", "secret", cursor, 0, SETTINGS);
    }

    private record Fixture(Store store, Folder folder, IMAPMessage message) {
    }
}
