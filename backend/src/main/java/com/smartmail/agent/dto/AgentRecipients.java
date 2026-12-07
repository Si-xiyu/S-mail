package com.smartmail.agent.dto;

import java.util.List;

public record AgentRecipients(List<String> to, List<String> cc, List<String> bcc) {
    public AgentRecipients {
        to = to == null ? List.of() : List.copyOf(to);
        cc = cc == null ? List.of() : List.copyOf(cc);
        bcc = bcc == null ? List.of() : List.copyOf(bcc);
    }
}
