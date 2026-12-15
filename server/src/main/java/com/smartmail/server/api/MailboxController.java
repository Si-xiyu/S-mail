package com.smartmail.server.api;

import com.smartmail.server.domain.Mailbox;
import com.smartmail.server.service.MailboxService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/native/mailboxes")
public class MailboxController {
    private final MailboxService mailboxes;

    public MailboxController(MailboxService mailboxes) {
        this.mailboxes = mailboxes;
    }

    @PostMapping
    public ResponseEntity<MailboxDtos.MailboxResponse> create(
            @Valid @RequestBody MailboxDtos.CreateMailboxRequest request) {
        Mailbox created = mailboxes.create(request.localPart(), request.displayName());
        return ResponseEntity.status(HttpStatus.CREATED).body(MailboxDtos.MailboxResponse.from(created));
    }

    @GetMapping
    public MailboxDtos.MailboxResponse byAddress(@RequestParam("address") String address) {
        return MailboxDtos.MailboxResponse.from(mailboxes.byAddress(address));
    }

    @GetMapping("/{mailboxId}")
    public MailboxDtos.MailboxResponse get(@PathVariable String mailboxId) {
        return MailboxDtos.MailboxResponse.from(mailboxes.requireActive(mailboxId));
    }

    @DeleteMapping("/{mailboxId}")
    public MailboxDtos.DeleteMailboxResponse delete(@PathVariable String mailboxId,
                                                    @Valid @RequestBody MailboxDtos.DeleteMailboxRequest request) {
        MailboxService.DeleteResult result = mailboxes.delete(mailboxId, request.confirmAddress());
        return MailboxDtos.DeleteMailboxResponse.from(result.mailbox(), result.alreadyDeleted());
    }
}
