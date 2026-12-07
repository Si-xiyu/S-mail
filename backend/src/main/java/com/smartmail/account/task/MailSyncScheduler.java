package com.smartmail.account.task;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.account.service.MailAccountService;
import com.smartmail.provider.MailProviderType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "smartmail.sync.enabled", havingValue = "true", matchIfMissing = true)
public class MailSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(MailSyncScheduler.class);

    private final MailAccountMapper mailAccountMapper;
    private final MailAccountService mailAccountService;

    public MailSyncScheduler(MailAccountMapper mailAccountMapper, MailAccountService mailAccountService) {
        this.mailAccountMapper = mailAccountMapper;
        this.mailAccountService = mailAccountService;
    }

    @Scheduled(fixedDelayString = "${smartmail.sync.interval-ms:120000}", initialDelay = 30000)
    public void syncActiveExternalAccounts() {
        List<MailAccount> accounts = mailAccountMapper.listActiveByProviderType(MailProviderType.IMAP_SMTP.name());
        for (MailAccount account : accounts) {
            try {
                mailAccountService.syncAccountSystem(account);
            } catch (Exception ex) {
                log.warn("Background IMAP sync failed for accountId={} email={}: {}",
                        account.getId(), account.getEmailAddress(), ex.getMessage());
            }
        }
    }
}
