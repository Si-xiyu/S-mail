package com.smartmail.server.api;

import com.smartmail.server.domain.Submission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class SubmissionDtos {
    private SubmissionDtos() {
    }

    public record AttachmentInput(@NotBlank(message = "filename is required") String filename,
                                  String contentType,
                                  @NotBlank(message = "contentBase64 is required") String contentBase64) {
    }

    public record SubmitRequest(@NotEmpty(message = "at least one To recipient is required") List<String> to,
                                List<String> cc,
                                List<String> bcc,
                                @Size(max = 998, message = "subject must be at most 998 characters") String subject,
                                String text,
                                String html,
                                @Valid List<AttachmentInput> attachments,
                                String inReplyTo,
                                List<String> references) {
    }

    public record RecipientResult(String address, String status, String lastError) {
    }

    public record SubmissionResponse(String submissionId, String mailboxId, String status,
                                     List<String> recipients, List<RecipientResult> recipientResults,
                                     int attempts, String lastError,
                                     String rfcMessageId, String submittedAt, String updatedAt,
                                     String deliveredAt) {
        public static SubmissionResponse from(Submission submission, List<String> recipients,
                                              List<RecipientResult> recipientResults) {
            return new SubmissionResponse(submission.id(), submission.mailboxId(), submission.status(),
                    recipients, recipientResults, submission.attempts(), submission.lastError(),
                    submission.rfcMessageId(), iso(submission.createdAt()), iso(submission.updatedAt()),
                    submission.deliveredAt() == null ? null : iso(submission.deliveredAt()));
        }

        private static String iso(long epochMillis) {
            return Instant.ofEpochMilli(epochMillis).toString();
        }
    }

    public record SubmissionListResponse(List<SubmissionResponse> items, int limit, int offset) {
    }
}
