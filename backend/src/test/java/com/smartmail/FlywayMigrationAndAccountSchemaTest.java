package com.smartmail;

import com.smartmail.account.dto.DisconnectAccountResponse;
import com.smartmail.account.dto.MailAccountResponse;
import com.smartmail.account.dto.ProvisionSmartMailAccountRequest;
import com.smartmail.account.service.MailAccountService;
import com.smartmail.auth.dto.AuthResponse;
import com.smartmail.auth.dto.RegisterRequest;
import com.smartmail.auth.service.AuthService;
import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.dto.MailSendResponse;
import com.smartmail.mail.dto.SendMailRequest;
import com.smartmail.mail.service.MailService;
import com.smartmail.search.dto.SearchResultResponse;
import com.smartmail.search.service.SearchService;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import com.smartmail.workspace.dto.MailItemBriefResponse;
import com.smartmail.workspace.service.WorkspaceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("dev")
class FlywayMigrationAndAccountSchemaTest {

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private AuthService authService;

    @Autowired
    private MailAccountService mailAccountService;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private SearchService searchService;

    @Autowired
    private MailService mailService;

    @AfterEach
    void cleanup() {
        UserContext.clear();
    }

    @Test
    void flywayAndDemoSeedProvisionMultiAccountsForDemoAndZeroAccountsForNewUsers() {
        SysUser demo = userMapper.findByEmail("demo@smartmail.local");
        assertThat(demo).isNotNull();
        UserContext.set(new CurrentUser(demo.getId(), demo.getEmail(), demo.getUsername()));

        List<MailAccountResponse> demoAccounts = mailAccountService.listForCurrentUser();
        assertThat(demoAccounts).hasSize(2);
        assertThat(demoAccounts).extracting(MailAccountResponse::emailAddress)
                .containsExactlyInAnyOrder("demo@smartmail.local", "demo-work@smartmail.local");

        MailAccountResponse workAccount = demoAccounts.stream()
                .filter(a -> "demo-work@smartmail.local".equals(a.emailAddress()))
                .findFirst()
                .orElseThrow();

        PageResponse<MailItemBriefResponse> workInbox = workspaceService.listMailItems(
                "inbox", null, null, workAccount.id(), 1, 20);
        assertThat(workInbox.records()).isNotEmpty();
        assertThat(workInbox.records())
                .allMatch(r -> workAccount.id().equals(r.accountId())
                        && "demo-work@smartmail.local".equals(r.accountEmail()));

        PageResponse<SearchResultResponse> searchAll = searchService.search(
                "联调", null, null, null, null, null, null, null, workAccount.id(), 1, 20);
        assertThat(searchAll.records()).isNotEmpty();

        // Register a brand-new user: Option B (Mail-0/Zero model) -> 0 mailboxes initially
        AuthResponse registered = authService.register(new RegisterRequest(
                "zero-user@example.com", "Zero Tester", "Pass12345!"));
        UserContext.set(new CurrentUser(registered.userId(), registered.email(), registered.username()));
        assertThat(mailAccountService.listForCurrentUser()).isEmpty();

        // Provision a SmartMail account, receive mail, then test two-stage disconnect + purge
        MailAccountResponse provisioned = mailAccountService.provisionSmartMailAccount(
                new ProvisionSmartMailAccountRequest("zero_box", "Zero Box", null));
        assertThat(provisioned.emailAddress()).isEqualTo("zero_box@smartmail.local");
        assertThat(provisioned.isDefault()).isTrue();

        MailSendResponse sendSelf = mailService.send(new SendMailRequest(
                List.of("zero_box@smartmail.local"), List.of(), List.of(),
                "Welcome to multi-account SmartMail", "Testing Flyway + SmartMailProvider", null, List.of(), null,
                provisioned.id()
        ));
        assertThat(sendSelf.delivery().delivered()).containsExactly("zero_box@smartmail.local");

        DisconnectAccountResponse softDisconnect = mailAccountService.disconnectAccount(provisioned.id(), false);
        assertThat(softDisconnect.status()).isEqualTo("DISCONNECTED");
        assertThat(workspaceService.listMailItems("inbox", null, null, provisioned.id(), 1, 20).records())
                .hasSize(1);

        DisconnectAccountResponse purged = mailAccountService.disconnectAccount(provisioned.id(), true);
        assertThat(purged.status()).isEqualTo("PURGED");
        assertThat(purged.purgedItemsCount()).isGreaterThanOrEqualTo(2L);
        assertThat(mailAccountService.listForCurrentUser()).isEmpty();
    }
}
