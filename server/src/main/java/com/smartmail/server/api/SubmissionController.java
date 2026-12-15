package com.smartmail.server.api;

import com.smartmail.server.service.OutboundSubmissionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/native/mailboxes/{mailboxId}/submissions")
public class SubmissionController {
    private final OutboundSubmissionService submissions;

    public SubmissionController(OutboundSubmissionService submissions) {
        this.submissions = submissions;
    }

    @GetMapping
    public SubmissionDtos.SubmissionListResponse list(@PathVariable String mailboxId,
                                                       @RequestParam(defaultValue = "50") int limit,
                                                       @RequestParam(defaultValue = "0") int offset) {
        return submissions.list(mailboxId, limit, offset);
    }

    @GetMapping("/{submissionId}")
    public SubmissionDtos.SubmissionResponse get(@PathVariable String mailboxId,
                                                  @PathVariable String submissionId) {
        return submissions.get(mailboxId, submissionId);
    }
}
