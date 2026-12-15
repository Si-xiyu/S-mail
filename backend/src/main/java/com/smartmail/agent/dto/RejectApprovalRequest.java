package com.smartmail.agent.dto;

import jakarta.validation.constraints.Size;

public record RejectApprovalRequest(@Size(max = 500) String reason) {
}
