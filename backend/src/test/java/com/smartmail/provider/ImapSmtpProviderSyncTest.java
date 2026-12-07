package com.smartmail.provider;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
