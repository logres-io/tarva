package dev.tarva.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/// Mail over TLS, to a server whose certificate the client trusts.
final class SmtpTlsTest {

  private static final char[] PASSWORD = "changeit".toCharArray();

  @TempDir Path dir;

  @ParameterizedTest
  @ValueSource(strings = {"tls", "ssl"})
  void sendsWhenTheCertificateIsForTheServer(String encryption) throws Exception {
    SSLContext tls = tlsFor("localhost");
    try (TlsSmtpServer server = new TlsSmtpServer(tls, "ssl".equals(encryption))) {
      mailer(server, tls, encryption).send(email());
      assertThat(server.commands).anyMatch(c -> c.startsWith("AUTH PLAIN")).contains("DATA");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"tls", "ssl"})
  void sendsNoPasswordWhenTheCertificateIsForAnotherServer(String encryption) throws Exception {
    SSLContext tls = tlsFor("mail.attacker.test");
    try (TlsSmtpServer server = new TlsSmtpServer(tls, "ssl".equals(encryption))) {
      assertThatThrownBy(() -> mailer(server, tls, encryption).send(email()))
          .isInstanceOf(MailException.class)
          .hasStackTraceContaining("localhost");
      assertThat(server.commands).noneMatch(c -> c.startsWith("AUTH"));
    }
  }

  private static SmtpMailer mailer(TlsSmtpServer server, SSLContext tls, String encryption) {
    SmtpConfig config = new SmtpConfig(
        "localhost", server.port(), "ada", "s3cret", encryption, Duration.ofSeconds(5), "localhost");
    return new SmtpMailer(config, InstantSource.system(), tls.getSocketFactory());
  }

  private static Email email() {
    return MailMessage.create()
        .subject("Hi")
        .text("Hello")
        .build(
            new Address("noreply@tarva.test", null),
            List.of(new Address("alice@example.com", null)),
            List.of(),
            List.of(),
            List.of());
  }

  /// A key and a certificate for `host`, trusted by both sides.
  private SSLContext tlsFor(String host) throws Exception {
    Path store = dir.resolve(host + ".p12");
    Process keytool = new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
            "-genkeypair", "-alias", "smtp", "-keyalg", "EC", "-dname", "CN=" + host,
            "-ext", "san=dns:" + host, "-validity", "2", "-storetype", "PKCS12",
            "-keystore", store.toString(), "-storepass", new String(PASSWORD))
        .inheritIO()
        .start();
    assertThat(keytool.waitFor()).isZero();
    KeyStore keys = KeyStore.getInstance("PKCS12");
    try (InputStream in = Files.newInputStream(store)) {
      keys.load(in, PASSWORD);
    }
    KeyStore trusted = KeyStore.getInstance("PKCS12");
    trusted.load(null, null);
    trusted.setCertificateEntry("smtp", keys.getCertificate("smtp"));
    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    kmf.init(keys, PASSWORD);
    TrustManagerFactory tmf =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tmf.init(trusted);
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
    return context;
  }

  private static final class TlsSmtpServer implements AutoCloseable {
    final List<String> commands = new CopyOnWriteArrayList<>();
    private final ServerSocket server;
    private final SSLContext tls;

    TlsSmtpServer(SSLContext tls, boolean fromTheStart) throws IOException {
      this.tls = tls;
      this.server = new ServerSocket(0, 8, InetAddress.getByName("localhost"));
      Thread.ofVirtual().start(() -> {
        try (Socket plain = server.accept()) {
          converse(fromTheStart ? secure(plain) : plain, true);
        } catch (IOException ignored) {
          // The client refused the certificate.
        }
      });
    }

    int port() {
      return server.getLocalPort();
    }

    private Socket secure(Socket plain) throws IOException {
      SSLSocket secured =
          (SSLSocket) tls.getSocketFactory().createSocket(plain, "localhost", plain.getPort(), true);
      secured.setUseClientMode(false);
      secured.startHandshake();
      return secured;
    }

    private void converse(Socket socket, boolean greet) throws IOException {
      BufferedReader in = new BufferedReader(
          new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
      OutputStream out = socket.getOutputStream();
      if (greet) {
        reply(out, "220 ready");
      }
      boolean data = false;
      for (String line = in.readLine(); line != null; line = in.readLine()) {
        if (data) {
          if (".".equals(line)) {
            data = false;
            reply(out, "250 queued");
          }
          continue;
        }
        commands.add(line);
        if ("STARTTLS".equals(line)) {
          reply(out, "220 go ahead");
          converse(secure(socket), false);
          return;
        }
        data = "DATA".equals(line);
        String answer = data ? "354 go" : line.startsWith("AUTH") ? "235 ok" : "250 ok";
        reply(out, "QUIT".equals(line) ? "221 bye" : answer);
      }
    }

    private static void reply(OutputStream out, String line) throws IOException {
      out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
      out.flush();
    }

    @Override
    public void close() throws IOException {
      server.close();
    }
  }
}
