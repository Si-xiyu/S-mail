package com.smartmail.server.smtp;

import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.service.InboundMailService;
import com.smartmail.server.service.MailboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class NativeSmtpServer implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(NativeSmtpServer.class);

    private final NativeServerProperties properties;
    private final MailboxService mailboxes;
    private final InboundMailService inbound;

    private final AtomicInteger threads = new AtomicInteger();
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService workers;
    private volatile Semaphore connections;
    private volatile boolean running;
    private volatile int boundPort = -1;
    private volatile SSLContext sslContext;

    public NativeSmtpServer(NativeServerProperties properties, MailboxService mailboxes, InboundMailService inbound) {
        this.properties = properties;
        this.mailboxes = mailboxes;
        this.inbound = inbound;
    }

    public int getPort() {
        return boundPort;
    }

    @Override
    public void start() {
        if (!properties.getSmtp().isEnabled()) {
            log.info("Native SMTP server is disabled");
            return;
        }
        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(properties.getSmtp().getHost(), properties.getSmtp().getPort()));
            this.serverSocket = socket;
            this.boundPort = socket.getLocalPort();
            this.sslContext = loadTlsContext();
            this.connections = new Semaphore(Math.max(1, properties.getSmtp().getMaxConnections()));
            this.workers = Executors.newFixedThreadPool(Math.max(1, properties.getSmtp().getMaxConnections()), runnable -> {
                Thread thread = new Thread(runnable, "native-smtp-" + threads.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            });
            this.running = true;
            this.acceptThread = new Thread(this::acceptLoop, "native-smtp-accept");
            this.acceptThread.setDaemon(true);
            this.acceptThread.start();
            log.info("Native SMTP listening on {}:{} as {}", properties.getSmtp().getHost(), boundPort,
                    properties.getSmtp().getHostname());
        } catch (IOException ex) {
            throw new IllegalStateException("cannot start native SMTP server on port "
                    + properties.getSmtp().getPort(), ex);
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                if (!connections.tryAcquire()) {
                    rejectBusy(socket);
                    continue;
                }
                try {
                    workers.execute(() -> handle(socket));
                } catch (java.util.concurrent.RejectedExecutionException ex) {
                    connections.release();
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                }
            } catch (IOException ex) {
                if (running) log.warn("Native SMTP accept failed", ex);
            }
        }
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(properties.getSmtp().getTimeoutMs());
            new SmtpSession(socket, properties, mailboxes, inbound, sslContext).run();
        } catch (IOException ex) {
            log.debug("Native SMTP session ended: {}", ex.getMessage());
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            connections.release();
        }
    }

    private void rejectBusy(Socket socket) {
        try (socket) {
            socket.getOutputStream().write(("421 4.3.2 " + properties.getSmtp().getHostname()
                    + " too many connections\r\n").getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
        } catch (IOException ignored) {
        }
    }

    private SSLContext loadTlsContext() {
        if (!properties.getSmtp().getTls().isEnabled()) return null;
        String keystore = properties.getSmtp().getTls().getKeystore();
        if (keystore == null || keystore.isBlank()) {
            throw new IllegalStateException("SMTP TLS is enabled but no keystore is configured");
        }
        char[] password = properties.getSmtp().getTls().getKeystorePassword().toCharArray();
        try (InputStream in = Files.newInputStream(Path.of(keystore))) {
            KeyStore store = KeyStore.getInstance(properties.getSmtp().getTls().getKeystoreType());
            store.load(in, password);
            KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            managers.init(store, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(managers.getKeyManagers(), null, null);
            log.info("Native SMTP STARTTLS enabled");
            return context;
        } catch (Exception ex) {
            throw new IllegalStateException("cannot load SMTP TLS keystore " + keystore, ex);
        }
    }

    @Override
    public void stop() {
        running = false;
        ServerSocket socket = serverSocket;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        ExecutorService pool = workers;
        if (pool != null) {
            pool.shutdownNow();
            try {
                pool.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        Thread accept = acceptThread;
        if (accept != null) {
            try {
                accept.join(5000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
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
        return 0;
    }
}
