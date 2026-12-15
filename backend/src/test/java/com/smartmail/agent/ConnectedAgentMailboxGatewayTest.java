package com.smartmail.agent;

import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.AgentKeyService;
import com.smartmail.agent.key.MailboxKind;
import com.smartmail.agent.key.SendPolicy;
import com.smartmail.agent.send.AgentOutgoingMessage;
import com.smartmail.agent.send.AgentSubmission;
import com.smartmail.agent.send.ConnectedAgentMailboxGateway;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.mail.dto.MailSendResponse;
import com.smartmail.mail.dto.SendMailRequest;
import com.smartmail.provider.MailSendException;
import com.smartmail.provider.ProviderMailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class ConnectedAgentMailboxGatewayTest {

    private final ProviderMailService provider = mock(ProviderMailService.class);
    private final AgentKeyService keys = mock(AgentKeyService.class);
    private final ConnectedAgentMailboxGateway gateway = new ConnectedAgentMailboxGateway(provider, keys);
    private final AgentKeyPrincipal principal = new AgentKeyPrincipal(
            "key_1", 1L, MailboxKind.CONNECTED, 5L, "agent@example.net", SendPolicy.DIRECT);

    @BeforeEach
    void setUp() {
        when(keys.findRevalidated("key_1")).thenReturn(java.util.Optional.of(principal));
    }

    @Test
    void submitsThroughConnectedMailboxIdentityAndPreservesExistingRequestFields() {
        when(provider.mailboxEmail(1L, 5L)).thenReturn("agent@example.net");
        when(provider.sendForUser(anyLong(), anyLong(), any(SendMailRequest.class)))
                .thenReturn(new MailSendResponse(9L, "SM-9", List.of(), List.of(), List.of("alice@example.com")));

        AgentSubmission result = gateway.submit(principal, "agent@example.net",
                new AgentOutgoingMessage(List.of("alice@example.com"), null, null,
                        "subject", "text", null, List.of(7L)));

        assertThat(result.status()).isEqualTo("SUBMITTED");
        assertThat(result.mailId()).isEqualTo(9L);
        ArgumentCaptor<SendMailRequest> request = ArgumentCaptor.forClass(SendMailRequest.class);
        verify(provider).sendForUser(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq(5L), request.capture());
        assertThat(request.getValue().accountId()).isEqualTo(5L);
        assertThat(request.getValue().to()).containsExactly("alice@example.com");
        assertThat(request.getValue().pendingAttachmentIds()).containsExactly(7L);
    }

    @Test
    void refusesMailboxIdentityChangeBeforeCallingProvider() {
        when(provider.mailboxEmail(1L, 5L)).thenReturn("changed@example.net");

        AgentSubmission result = gateway.submit(principal, "agent@example.net",
                new AgentOutgoingMessage(List.of("alice@example.com"), null, null,
                        "subject", "text", null, List.of()));

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error()).contains("身份已变化");
        verify(provider, never()).sendForUser(anyLong(), anyLong(), any());
    }

    @Test
    void distinguishesKnownFailureFromUnknownSubmissionResult() {
        when(provider.mailboxEmail(1L, 5L)).thenReturn("agent@example.net");
        doThrow(new MailSendException(MailSendException.Outcome.NOT_SUBMITTED, "SMTP 连接失败，邮件未提交"))
                .when(provider).sendForUser(anyLong(), anyLong(), any());
        assertThat(gateway.submit(principal, "agent@example.net", message()).status()).isEqualTo("FAILED");

        doThrow(new MailSendException(MailSendException.Outcome.UNKNOWN, "SMTP 提交失败或结果未知"))
                .when(provider).sendForUser(anyLong(), anyLong(), any());
        assertThat(gateway.submit(principal, "agent@example.net", message()).status()).isEqualTo("UNKNOWN");
    }

    @Test
    void revokedKeyIsRejectedAtTheFinalCheckBeforeProvider() {
        when(provider.mailboxEmail(1L, 5L)).thenReturn("agent@example.net");
        when(keys.findRevalidated("key_1")).thenReturn(java.util.Optional.empty());

        AgentSubmission result = gateway.submit(principal, "agent@example.net", message());

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error()).contains("已撤销");
        verify(provider, never()).sendForUser(anyLong(), anyLong(), any());
    }

    @Test
    void directRequestIsRejectedIfPolicyTightensBeforeProvider() {
        when(provider.mailboxEmail(1L, 5L)).thenReturn("agent@example.net");
        when(keys.findRevalidated("key_1")).thenReturn(java.util.Optional.of(new AgentKeyPrincipal(
                "key_1", 1L, MailboxKind.CONNECTED, 5L, "agent@example.net", SendPolicy.APPROVAL_REQUIRED)));
        AgentOutgoingMessage direct = new AgentOutgoingMessage(List.of("alice@example.com"), null, null,
                "subject", "text", null, List.of(), SendPolicy.DIRECT);

        AgentSubmission result = gateway.submit(principal, "agent@example.net", direct);

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error()).contains("收紧");
        verify(provider, never()).sendForUser(anyLong(), anyLong(), any());
    }

    @Test
    void nativeMailboxCannotUseConnectedGatewayYet() {
        AgentKeyPrincipal nativeKey = new AgentKeyPrincipal(
                "key_native", 1L, MailboxKind.NATIVE, 5L, "agent@smail.example", SendPolicy.DIRECT);
        assertThatThrownBy(() -> gateway.resolveEmail(nativeKey))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("尚未接入");
    }

    private AgentOutgoingMessage message() {
        return new AgentOutgoingMessage(List.of("alice@example.com"), null, null,
                "subject", "text", null, List.of());
    }
}
