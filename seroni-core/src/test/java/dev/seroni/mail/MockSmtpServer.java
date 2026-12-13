package dev.seroni.mail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/// Minimal local RFC 5321 TCP server on `127.0.0.1:0` for testing [SmtpMailer] over real sockets.
final class MockSmtpServer implements AutoCloseable {

  private final ServerSocket server;
  private final List<String> commands = new CopyOnWriteArrayList<>();
  private volatile String lastData = "";
  private final Thread listener;

  MockSmtpServer() throws IOException {
    this.server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
    this.listener = Thread.ofVirtual().start(this::acceptLoop);
  }

  int port() {
    return server.getLocalPort();
  }

  List<String> commands() {
    return List.copyOf(commands);
  }

  String lastData() {
    return lastData;
  }

  private void acceptLoop() {
    while (!server.isClosed()) {
      try (Socket sock = server.accept();
          BufferedReader in =
              new BufferedReader(
                  new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
          PrintWriter out =
              new PrintWriter(
                  new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true)) {
        out.print("220 mock.local ESMTP\r\n");
        out.flush();
        String line;
        while ((line = in.readLine()) != null) {
          commands.add(line);
          if (line.startsWith("EHLO")) {
            out.print("250-mock.local\r\n250 AUTH PLAIN\r\n");
            out.flush();
          } else if (line.startsWith("AUTH PLAIN")) {
            out.print("235 Authentication successful\r\n");
            out.flush();
          } else if (line.startsWith("MAIL FROM") || line.startsWith("RCPT TO")) {
            out.print("250 OK\r\n");
            out.flush();
          } else if ("DATA".equals(line)) {
            out.print("354 End data with <CRLF>.<CRLF>\r\n");
            out.flush();
            StringBuilder data = new StringBuilder();
            String d;
            while ((d = in.readLine()) != null && !".".equals(d)) {
              data.append(d).append('\n');
            }
            lastData = data.toString();
            out.print("250 Queued\r\n");
            out.flush();
          } else if ("QUIT".equals(line)) {
            out.print("221 Bye\r\n");
            out.flush();
            break;
          }
        }
      } catch (IOException ignored) {
      }
    }
  }

  @Override
  public void close() throws IOException {
    server.close();
    listener.interrupt();
  }
}
