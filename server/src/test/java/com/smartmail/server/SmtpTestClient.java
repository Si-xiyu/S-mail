package com.smartmail.server;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

final class SmtpTestClient implements AutoCloseable {
    private Socket socket;
    private BufferedReader reader;
    private BufferedWriter writer;

    SmtpTestClient(int port) throws Exception {
        this.socket = new Socket("127.0.0.1", port);
        this.socket.setSoTimeout(5000);
        this.reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        this.writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    String greeting() throws Exception {
        return readReply();
    }

    String command(String command) throws Exception {
        writer.write(command);
        writer.write("\r\n");
        writer.flush();
        return readReply();
    }

    String deliver(String from, String to, String raw) throws Exception {
        return deliver(from, to, raw, false);
    }

    String deliverTls(String from, String to, String raw) throws Exception {
        return deliver(from, to, raw, true);
    }

    private String deliver(String from, String to, String raw, boolean tls) throws Exception {
        String greeting = greeting();
        if (!greeting.startsWith("220")) throw new IllegalStateException(greeting);
        String ehlo = command("EHLO test.local");
        if (!ehlo.contains("250")) throw new IllegalStateException(ehlo);
        if (tls) {
            startTls();
            String secondEhlo = command("EHLO test.local");
            if (!secondEhlo.contains("250")) throw new IllegalStateException(secondEhlo);
        }
        String mail = command("MAIL FROM:<" + from + ">");
        if (!mail.startsWith("250")) throw new IllegalStateException(mail);
        String rcpt = command("RCPT TO:<" + to + ">");
        if (!rcpt.startsWith("250")) throw new IllegalStateException(rcpt);
        String data = command("DATA");
        if (!data.startsWith("354")) throw new IllegalStateException(data);
        for (String line : raw.split("\r\n", -1)) {
            if (line.startsWith(".")) writer.write(".");
            writer.write(line);
            writer.write("\r\n");
        }
        writer.write(".\r\n");
        writer.flush();
        String result = readReply();
        command("QUIT");
        return result;
    }

    private void startTls() throws Exception {
        String response = command("STARTTLS");
        if (!response.startsWith("220")) throw new IllegalStateException(response);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }}, new SecureRandom());
        SSLSocket ssl = (SSLSocket) context.getSocketFactory()
                .createSocket(socket, "127.0.0.1", socket.getPort(), true);
        ssl.setUseClientMode(true);
        ssl.startHandshake();
        this.socket = ssl;
        this.reader = new BufferedReader(new InputStreamReader(ssl.getInputStream(), StandardCharsets.UTF_8));
        this.writer = new BufferedWriter(new OutputStreamWriter(ssl.getOutputStream(), StandardCharsets.UTF_8));
    }

    String rcptReply(String to) throws Exception {
        String greeting = greeting();
        if (!greeting.startsWith("220")) throw new IllegalStateException(greeting);
        command("EHLO test.local");
        command("MAIL FROM:<alice@gmail.com>");
        return command("RCPT TO:<" + to + ">");
    }

    void envelope(String from, String... recipients) throws Exception {
        if (!greeting().startsWith("220")) throw new IllegalStateException("no greeting");
        if (!command("EHLO test.local").contains("250")) throw new IllegalStateException("EHLO failed");
        if (!command("MAIL FROM:<" + from + ">").startsWith("250")) {
            throw new IllegalStateException("MAIL failed");
        }
        for (String recipient : recipients) {
            String reply = command("RCPT TO:<" + recipient + ">");
            if (!reply.startsWith("250")) throw new IllegalStateException(reply);
        }
    }

    String data(String raw) throws Exception {
        String reply = command("DATA");
        if (!reply.startsWith("354")) return reply;
        for (String line : raw.split("\r\n", -1)) {
            if (line.startsWith(".")) writer.write(".");
            writer.write(line);
            writer.write("\r\n");
        }
        writer.write(".\r\n");
        writer.flush();
        return readReply();
    }

    void writeIncompleteData(String raw) throws Exception {
        String reply = command("DATA");
        if (!reply.startsWith("354")) throw new IllegalStateException(reply);
        for (String line : raw.split("\r\n", -1)) {
            writer.write(line);
            writer.write("\r\n");
        }
        writer.flush();
        socket.close();
    }

    String dataCommand() throws Exception {
        return command("DATA");
    }

    String sendDataBody(String raw) throws Exception {
        for (String line : raw.split("\r\n", -1)) {
            if (line.startsWith(".")) writer.write(".");
            writer.write(line);
            writer.write("\r\n");
        }
        writer.write(".\r\n");
        writer.flush();
        return readReply();
    }

    private String readReply() throws Exception {
        String first = reader.readLine();
        if (first == null) throw new IllegalStateException("SMTP server closed the connection");
        StringBuilder result = new StringBuilder(first);
        if (first.length() >= 4 && first.charAt(3) == '-') {
            String code = first.substring(0, 3);
            while (true) {
                String line = reader.readLine();
                if (line == null) break;
                result.append('\n').append(line);
                if (line.startsWith(code + " ")) break;
            }
        }
        return result.toString();
    }

    @Override
    public void close() throws Exception {
        socket.close();
    }
}
