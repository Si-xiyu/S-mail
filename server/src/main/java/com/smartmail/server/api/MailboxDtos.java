package com.smartmail.server.api;

import com.smartmail.server.domain.Mailbox;
import jakarta.validation.constraints.NotBlank;

import java.time.Instant;

public final class MailboxDtos {
    private MailboxDtos() {
    }

    public record CreateMailboxRequest(@NotBlank(message = "localPart is required") String localPart,
                                       String displayName) {
    }

    public record DeleteMailboxRequest(@NotBlank(message = "confirmAddress is required") String confirmAddress) {
    }

    public record MailboxResponse(String id, String address, String localPart, String displayName,
                                  String status, int generation, String createdAt, String deletedAt) {
        public static MailboxResponse from(Mailbox mailbox) {
            return new MailboxResponse(mailbox.id(), mailbox.address(), mailbox.localPart(),
                    mailbox.displayName(), mailbox.status(), mailbox.generation(),
                    Instant.ofEpochMilli(mailbox.createdAt()).toString(),
                    mailbox.deletedAt() == null ? null : Instant.ofEpochMilli(mailbox.deletedAt()).toString());
        }
    }

    public record DeleteMailboxResponse(String id, String address, String status, boolean alreadyDeleted,
                                        String deletedAt) {
        public static DeleteMailboxResponse from(Mailbox mailbox, boolean alreadyDeleted) {
            return new DeleteMailboxResponse(mailbox.id(), mailbox.address(), mailbox.status(), alreadyDeleted,
                    mailbox.deletedAt() == null ? null : Instant.ofEpochMilli(mailbox.deletedAt()).toString());
        }
    }
}
