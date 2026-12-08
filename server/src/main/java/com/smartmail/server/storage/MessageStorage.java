package com.smartmail.server.storage;

import com.smartmail.server.config.NativeServerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Stores raw RFC822 messages and attachments below a single root.
 *
 * <p>Database paths are relative so the whole storage directory can be moved. Disk names are
 * internal UUIDs, never user-supplied filenames, which keeps path traversal out of the filesystem.</p>
 */
@Component
public class MessageStorage {
    private static final Logger log = LoggerFactory.getLogger(MessageStorage.class);

    private final Path root;

    public MessageStorage(NativeServerProperties properties) throws IOException {
        this.root = Path.of(properties.getStoragePath()).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    public Path root() {
        return root;
    }

    public String writeInboundRaw(String mailboxId, String messageId, byte[] raw) throws IOException {
        String relative = "mailboxes/" + mailboxId + "/messages/" + messageId + ".eml";
        write(relative, raw);
        return relative;
    }

    public String writeAttachment(String mailboxId, String messageId, String attachmentId, byte[] bytes)
            throws IOException {
        String relative = "mailboxes/" + mailboxId + "/attachments/" + attachmentId;
        write(relative, bytes);
        return relative;
    }

    public String writeOutboundRaw(String mailboxId, String submissionId, byte[] raw) throws IOException {
        String relative = "mailboxes/" + mailboxId + "/outbound/" + submissionId + ".eml";
        write(relative, raw);
        return relative;
    }

    public InputStream open(String relative) throws IOException {
        Path path = resolve(relative);
        return Files.newInputStream(path);
    }

    public byte[] read(String relative) throws IOException {
        return Files.readAllBytes(resolve(relative));
    }

    public long size(String relative) throws IOException {
        return Files.size(resolve(relative));
    }

    public boolean exists(String relative) {
        try {
            return Files.isRegularFile(resolve(relative));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public void delete(String relative) {
        try {
            Files.deleteIfExists(resolve(relative));
        } catch (IOException ex) {
            throw new IllegalStateException("cannot delete native mail file", ex);
        }
    }

    public Path resolve(String relative) {
        Path candidate = root.resolve(relative).normalize();
        if (!candidate.startsWith(root)) {
            throw new IllegalArgumentException("path escapes native mail storage");
        }
        return candidate;
    }

    public void deleteMailbox(String mailboxId) throws IOException {
        requireUuid(mailboxId);
        Path dir = root.resolve("mailboxes").resolve(mailboxId).normalize();
        if (!dir.startsWith(root)) return;
        if (Files.notExists(dir)) return;
        if (!Files.exists(dir)) {
            throw new IOException("cannot determine whether native mailbox storage exists");
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (java.nio.file.NoSuchFileException alreadyGone) {
            // Another concurrent deletion completed first; the filesystem goal is satisfied.
        }
    }

    /**
     * Removes mailbox directories left behind by a crash or a completed deletion.
     * Only call this at startup, before accepting new SMTP traffic.
     */
    public void purgeOrphans(Set<String> keepMailboxIds) throws IOException {
        Path mailboxes = root.resolve("mailboxes");
        if (!Files.isDirectory(mailboxes)) return;
        try (Stream<Path> children = Files.list(mailboxes)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (!keepMailboxIds.contains(name)) {
                    log.info("Removing orphaned native mailbox storage {}", name);
                    try (Stream<Path> walk = Files.walk(child)) {
                        for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                            Files.deleteIfExists(path);
                        }
                    }
                }
            }
        }
    }

    private void write(String relative, byte[] bytes) throws IOException {
        Path target = resolve(relative);
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID());
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void requireUuid(String value) {
        try {
            UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("invalid mailbox id");
        }
    }
}
