package com.smartmail.server.api;

import com.smartmail.server.domain.MailAddress;
import com.smartmail.server.domain.StoredAttachment;
import com.smartmail.server.domain.StoredMessage;

import java.util.List;

public final class MessageDtos {
    private MessageDtos() {
    }

    public record Address(String address, String name) {
        public static Address from(MailAddress value) {
            return value == null ? new Address("(unknown)", null) : new Address(value.address(), value.name());
        }
    }

    public record Attachment(String id, String filename, String contentType, long sizeBytes, boolean inline) {
        public static Attachment from(StoredAttachment value) {
            return new Attachment(value.id(), value.filename(), value.contentType(), value.sizeBytes(),
                    value.inline());
        }
    }

    public record Summary(String id, Address from, List<Address> to, String subject, String receivedAt,
                          long sizeBytes, boolean hasAttachment, String preview) {
    }

    public record ListResponse(List<Summary> items, long total, int limit, int offset) {
    }

    public record Detail(String id, String mailboxId, String rfcMessageId, Address from, List<Address> to,
                         List<Address> cc, String subject, String receivedAt, long sizeBytes,
                         String text, String html, List<Attachment> attachments) {
        public static Detail from(StoredMessage message, List<Address> to, List<Address> cc,
                                  List<Attachment> attachments, String receivedAt) {
            return new Detail(message.id(), message.mailboxId(), message.rfcMessageId(),
                    new Address(message.fromAddress(), message.fromName()), to, cc, message.subject(),
                    receivedAt, message.sizeBytes(), message.textBody(), message.htmlBody(), attachments);
        }
    }
}
