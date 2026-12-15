package com.smartmail.server.api;

import com.smartmail.server.service.NativeMessageService;
import com.smartmail.server.service.OutboundSubmissionService;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/internal/v1/native/mailboxes/{mailboxId}/messages")
public class MessageController {
    private final NativeMessageService messages;
    private final OutboundSubmissionService submissions;

    public MessageController(NativeMessageService messages, OutboundSubmissionService submissions) {
        this.messages = messages;
        this.submissions = submissions;
    }

    @PostMapping
    public ResponseEntity<SubmissionDtos.SubmissionResponse> submit(
            @PathVariable String mailboxId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SubmissionDtos.SubmitRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(submissions.submit(mailboxId, idempotencyKey, request));
    }

    @GetMapping
    public MessageDtos.ListResponse list(@PathVariable String mailboxId,
                                         @RequestParam(defaultValue = "50") int limit,
                                         @RequestParam(defaultValue = "0") int offset) {
        return messages.list(mailboxId, limit, offset);
    }

    @GetMapping("/{messageId}")
    public MessageDtos.Detail detail(@PathVariable String mailboxId, @PathVariable String messageId) {
        return messages.detail(mailboxId, messageId);
    }

    @GetMapping("/{messageId}/raw")
    public ResponseEntity<InputStreamResource> raw(@PathVariable String mailboxId, @PathVariable String messageId)
            throws IOException {
        var raw = messages.raw(mailboxId, messageId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(messageId + ".eml", StandardCharsets.UTF_8)
                                .build().toString())
                .contentType(MediaType.parseMediaType("message/rfc822"))
                .contentLength(raw.size())
                .body(new InputStreamResource(raw.stream()));
    }

    @GetMapping("/{messageId}/attachments/{attachmentId}")
    public ResponseEntity<InputStreamResource> attachment(@PathVariable String mailboxId,
                                                          @PathVariable String messageId,
                                                          @PathVariable String attachmentId)
            throws IOException {
        var attachment = messages.attachment(mailboxId, messageId, attachmentId);
        MediaType type;
        try {
            type = MediaType.parseMediaType(attachment.contentType());
        } catch (RuntimeException ex) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(attachment.filename(), StandardCharsets.UTF_8).build().toString())
                .contentType(type)
                .contentLength(attachment.sizeBytes())
                .body(new InputStreamResource(attachment.stream()));
    }
}
