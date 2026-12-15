package com.smartmail.server.config;

import com.smartmail.server.service.DeliveryService;
import com.smartmail.server.service.MailboxService;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Runs deletion recovery and orphan storage cleanup before the SMTP server and web server accept
 * traffic. {@code Integer.MIN_VALUE} puts it ahead of NativeSmtpServer (phase 0) and Boot's web
 * server start lifecycle, so startup cleanup cannot race a freshly received message.
 */
@Component
public class StartupRecovery implements SmartLifecycle {
    private final MailboxService mailboxes;
    private final DeliveryService deliveries;
    private volatile boolean running;

    public StartupRecovery(MailboxService mailboxes, DeliveryService deliveries) {
        this.mailboxes = mailboxes;
        this.deliveries = deliveries;
    }

    @Override
    public void start() {
        mailboxes.recoverAfterRestart();
        deliveries.cleanupTerminalRawFiles();
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return Integer.MIN_VALUE;
    }
}
