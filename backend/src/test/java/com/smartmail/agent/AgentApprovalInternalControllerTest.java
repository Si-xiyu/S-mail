package com.smartmail.agent;

import com.smartmail.agent.approval.AgentApprovalService;
import com.smartmail.agent.controller.AgentApprovalInternalController;
import com.smartmail.agent.dto.CancelByKeyRequest;
import com.smartmail.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentApprovalInternalControllerTest {

    private final AgentApprovalService approvals = mock(AgentApprovalService.class);
    private final Environment environment = mock(Environment.class);

    @Test
    void rejectsSharedDevelopmentTokenOutsideDevelopmentProfile() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        var controller = new AgentApprovalInternalController(
                approvals, "smartmail-internal-dev-token", environment);

        assertThatThrownBy(() -> controller.cancelByKey("smartmail-internal-dev-token",
                new CancelByKeyRequest("key_1", "撤销")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
        verify(approvals, never()).cancelByKey(any(), any());
    }

    @Test
    void allowsConfiguredTokenOutsideDevelopmentProfile() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        when(approvals.cancelByKey("key_1", "撤销")).thenReturn(2);
        var controller = new AgentApprovalInternalController(
                approvals, "a-real-configured-token", environment);

        assertThat(controller.cancelByKey("a-real-configured-token",
                new CancelByKeyRequest("key_1", "撤销")).data()).containsEntry("cancelled", 2);
    }
}
