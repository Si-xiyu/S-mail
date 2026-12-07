package com.smartmail.server;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** Minimal SMTP relay used to exercise per-recipient temporary failures. */
final class FlakyRelay implements AutoCloseable {
    private final ServerSocket server;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final List<String> recipients = new CopyOnWriteArrayList<>();
    private final Thread thread;

    FlakyRelay() throws Exception {
        this.server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        this.thread = new Thread(this::acceptLoop, "flaky-relay");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    int port() {
        return server.getLocalPort();
    }

    List<String> recipients() {
        return recipients;
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket socket = server.accept();
                Thread handler = new Thread(() -> handle(socket), "flaky-relay-client");
                handler.setDaemon(true);
                handler.start();
            } catch (Exception ex) {
                if (running.get()) throw new IllegalStateException(ex);
            }
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.UTF_8));
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(),
                    StandardCharsets.UTF_8));
            write(writer, "220 flaky.test ESMTP");
            String line;
            while ((line = reader.readLine()) != null) {
                String upper = line.toUpperCase();
                if (upper.startsWith("EHLO")) {
                    write(writer, "250-flaky.test");
                    write(writer, "250 OK");
                } else if (upper.startsWith("MAIL")) {
                    write(writer, "250 2.1.0 Ok");
                } else if (upper.startsWith("RCPT")) {
                    String address = between(line, '<', '>');
                    recipients.add(address);
                    if (address.contains("bad")) {
                        write(writer, "451 4.3.0 temporary failure");
                        return;
                    }
                    write(writer, "250 2.1.5 Ok");
                } else if (upper.startsWith("DATA")) {
                    write(writer, "354 End data");
                    while ((line = reader.readLine()) != null && !line.equals(".")) {
                        // drain
                    }
                    write(writer, "250 2.0.0 accepted");
                } else if (upper.startsWith("QUIT")) {
                    write(writer, "221 2.0.0 Bye");
                    return;
                } else {
                    write(writer, "250 OK");
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String between(String value, char start, char end) {
        int left = value.indexOf(start);
        int right = value.indexOf(end, left + 1);
        return left >= 0 && right > left ? value.substring(left + 1, right) : value;
    }

    private static void write(BufferedWriter writer, String line) throws Exception {
        writer.write(line);
        writer.write("\r\n");
        writer.flush();
    }

    @Override
    public void close() throws Exception {
        running.set(false);
        server.close();
        thread.join(2000);
    }
}
