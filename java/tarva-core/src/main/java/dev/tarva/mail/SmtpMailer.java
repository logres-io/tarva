package dev.tarva.mail;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.jspecify.annotations.Nullable;

/// Pure-Java RFC 5321 SMTP [Mailer] supporting plain SMTP, `STARTTLS`, implicit TLS (`ssl`/`smtps`),
/// `AUTH PLAIN`, and RFC 5321 dot-stuffed MIME delivery via [MimeBuilder]. Runs cleanly on virtual
/// threads with zero third-party dependencies.
public final class SmtpMailer implements Mailer {

  private final SmtpConfig config;
  private final InstantSource clock;
  private final @Nullable SSLSocketFactory tlsFactory;

  public SmtpMailer(SmtpConfig config, InstantSource clock) {
    this(config, clock, null);
  }

  SmtpMailer(SmtpConfig config, InstantSource clock, @Nullable SSLSocketFactory tlsFactory) {
    this.config = config;
    this.clock = clock;
    this.tlsFactory = tlsFactory;
  }

  @Override
  public String mailerName() {
    return "smtp";
  }

  @Override
  public SentMessage send(Email email) {
    String enc = config.encryption().trim().toLowerCase(Locale.ROOT);
    boolean implicitTls = "ssl".equals(enc) || "smtps".equals(enc);
    boolean startTls = "tls".equals(enc) || "starttls".equals(enc);
    int timeoutMs = (int) Math.max(1000L, config.timeout().toMillis());

    Socket socket = null;
    try {
      socket = new Socket();
      socket.connect(new InetSocketAddress(config.host(), config.port()), timeoutMs);
      socket.setSoTimeout(timeoutMs);
      if (implicitTls) {
        socket = upgradeTls(socket);
      }

      InputStream in = new BufferedInputStream(socket.getInputStream());
      OutputStream out = new BufferedOutputStream(socket.getOutputStream());

      expectCode(readReply(in), 220, "greeting");
      writeLine(out, "EHLO " + config.ehloDomain());
      expectCode(readReply(in), 250, "EHLO");

      if (startTls) {
        writeLine(out, "STARTTLS");
        expectCode(readReply(in), 220, "STARTTLS");
        socket = upgradeTls(socket);
        in = new BufferedInputStream(socket.getInputStream());
        out = new BufferedOutputStream(socket.getOutputStream());
        writeLine(out, "EHLO " + config.ehloDomain());
        expectCode(readReply(in), 250, "EHLO after STARTTLS");
      }

      if (config.username() != null && !config.username().isEmpty()) {
        String pass = config.password() != null ? config.password() : "";
        String token =
            Base64.getEncoder()
                .encodeToString(
                    ("\0" + config.username() + "\0" + pass).getBytes(StandardCharsets.UTF_8));
        writeLine(out, "AUTH PLAIN " + token);
        expectCode(readReply(in), 235, "AUTH PLAIN");
      }

      writeLine(out, "MAIL FROM:<" + sanitizeAddress(email.from().email()) + ">");
      expectCode(readReply(in), 250, "MAIL FROM");

      List<Address> recipients = new ArrayList<>();
      recipients.addAll(email.to());
      recipients.addAll(email.cc());
      recipients.addAll(email.bcc());
      if (recipients.isEmpty()) {
        throw new MailException("SMTP send requires at least one recipient");
      }
      for (Address rcpt : recipients) {
        writeLine(out, "RCPT TO:<" + sanitizeAddress(rcpt.email()) + ">");
        int code = readReplyCode(readReply(in));
        if (code != 250 && code != 251) {
          throw new MailException("SMTP RCPT TO rejected recipient with code " + code);
        }
      }

      writeLine(out, "DATA");
      expectCode(readReply(in), 354, "DATA");

      byte[] mime = MimeBuilder.build(email, clock.instant());
      writeDotStuffed(out, mime);
      out.write("\r\n.\r\n".getBytes(StandardCharsets.US_ASCII));
      out.flush();
      expectCode(readReply(in), 250, "DATA body");

      try {
        writeLine(out, "QUIT");
        readReply(in);
      } catch (IOException ignored) {
      }

      return new SentMessage(UUID.randomUUID().toString(), email, mailerName(), clock.instant());
    } catch (IOException e) {
      throw new MailException("SMTP delivery failed to " + config.host() + ":" + config.port(), e);
    } finally {
      if (socket != null) {
        try {
          socket.close();
        } catch (IOException ignored) {
        }
      }
    }
  }

  private Socket upgradeTls(Socket plain) throws IOException {
    SSLSocketFactory factory =
        tlsFactory != null ? tlsFactory : (SSLSocketFactory) SSLSocketFactory.getDefault();
    SSLSocket tls = (SSLSocket) factory.createSocket(plain, config.host(), config.port(), true);
    // A socket checks only that the certificate is trusted. This also checks that it is for this host,
    // without which anyone with a certificate of their own could read the password.
    SSLParameters params = tls.getSSLParameters();
    params.setEndpointIdentificationAlgorithm("HTTPS");
    tls.setSSLParameters(params);
    tls.startHandshake();
    return tls;
  }

  private static void writeLine(OutputStream out, String line) throws IOException {
    out.write(line.getBytes(StandardCharsets.UTF_8));
    out.write('\r');
    out.write('\n');
    out.flush();
  }

  private static void writeDotStuffed(OutputStream out, byte[] mime) throws IOException {
    boolean lineStart = true;
    for (int i = 0; i < mime.length; i++) {
      byte b = mime[i];
      if (lineStart && b == '.') {
        out.write('.');
      }
      out.write(b);
      lineStart = (b == '\n');
    }
  }

  private static String readReply(InputStream in) throws IOException {
    StringBuilder full = new StringBuilder();
    while (true) {
      String line = readLine(in);
      if (line == null) {
        throw new MailException("SMTP server closed connection unexpectedly");
      }
      full.append(line).append('\n');
      if (line.length() < 4 || line.charAt(3) != '-') {
        return full.toString();
      }
    }
  }

  private static String readLine(InputStream in) throws IOException {
    StringBuilder sb = new StringBuilder();
    int b;
    while ((b = in.read()) != -1) {
      if (b == '\r') {
        continue;
      }
      if (b == '\n') {
        return sb.toString();
      }
      sb.append((char) b);
    }
    return sb.isEmpty() ? null : sb.toString();
  }

  private static void expectCode(String reply, int expected, String stage) {
    int code = readReplyCode(reply);
    if (code != expected) {
      throw new MailException(
          "SMTP " + stage + " failed: expected " + expected + ", got " + code + " (" + reply.trim() + ")");
    }
  }

  private static int readReplyCode(String reply) {
    if (reply.length() < 3) {
      return -1;
    }
    try {
      return Integer.parseInt(reply.substring(0, 3));
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  private static String sanitizeAddress(String email) {
    return email.replace("\r", "").replace("\n", "").trim();
  }
}
