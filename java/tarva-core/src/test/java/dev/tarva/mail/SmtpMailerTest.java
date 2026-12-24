package dev.tarva.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

final class SmtpMailerTest {

  @Test
  void deliversEmailWithAuthPlainAndDotStuffingOverRealTcpSocket() throws Exception {
    try (MockSmtpServer server = new MockSmtpServer();
        Application app =
            Application.configure(
                    Env.of(
                        Map.of(
                            "APP_ENV", "testing",
                            "MAIL_MAILER", "smtp",
                            "MAIL_HOST", "127.0.0.1",
                            "MAIL_PORT", Integer.toString(server.port()),
                            "MAIL_USERNAME", "postmaster",
                            "MAIL_PASSWORD", "secret",
                            "MAIL_ENCRYPTION", "none",
                            "MAIL_FROM_ADDRESS", "noreply@tarva.test")))
                .withClock(InstantSource.fixed(Instant.parse("2026-12-13T10:00:00Z")))
                .build()) {
      app.run(
          () ->
              Mail.to("alice@example.com")
                  .send(
                      MailMessage.create()
                          .subject("Welcome")
                          .text("Hello Alice\n.leading dot line")));

      assertThat(server.commands())
          .anyMatch(c -> c.startsWith("EHLO"))
          .anyMatch(c -> c.startsWith("AUTH PLAIN "))
          .contains("MAIL FROM:<noreply@tarva.test>", "RCPT TO:<alice@example.com>", "DATA", "QUIT");
      assertThat(server.lastData())
          .contains("Subject: Welcome")
          .contains("SGVsbG8gQWxpY2UKLmxlYWRpbmcgZG90IGxpbmU=");
    }
  }

  @Test
  void sendsOtherAlphabetsWithADateAndAnId() throws Exception {
    String subject = "Ihre Rechnung für März: 42 € – vielen Dank für Ihren Einkauf bei uns 🎉";
    try (MockSmtpServer server = new MockSmtpServer()) {
      SmtpConfig config = new SmtpConfig(
          "127.0.0.1", server.port(), null, null, "none", Duration.ofSeconds(5), "localhost");
      Email email =
          MailMessage.create()
              .subject(subject)
              .text("Grüße")
              .attach(MailAttachment.of("Rechnung März.pdf", new byte[] {1, 2}, "application/pdf"))
              .build(
                  new Address("billing@tarva.test", "Müller & Co"),
                  List.of(new Address("alice@example.com", null)),
                  List.of(),
                  List.of(),
                  List.of());
      new SmtpMailer(config, InstantSource.fixed(Instant.parse("2026-12-03T10:00:00Z"))).send(email);

      String data = server.lastData();
      assertThat(data).isASCII().contains("Date: Thu, 3 Dec 2026 10:00:00 +0000");
      assertThat(data).containsPattern("Message-ID: <[^>]+@tarva\\.test>");
      assertThat(data).contains("filename*=UTF-8''Rechnung%20M%C3%A4rz.pdf");
      assertThat(data.lines()).allMatch(line -> line.length() <= 110);
      String headers =
          Pattern.compile("=\\?UTF-8\\?B\\?([^?]*)\\?=")
              .matcher(data.replaceAll("\\?=\\s+=\\?", "?==?"))
              .replaceAll(
                  m ->
                      Matcher.quoteReplacement(
                          new String(Base64.getDecoder().decode(m.group(1)), StandardCharsets.UTF_8)));
      assertThat(headers)
          .contains("Subject: " + subject)
          .contains("From: Müller & Co <billing@tarva.test>");
    }
  }

  @Test
  void failoverDoesNotCountMailAsSentWhenEveryServiceFails() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "MAIL_MAILER", "failover",
                        "MAIL_HOST", "127.0.0.1",
                        "MAIL_PORT", "1",
                        "MAIL_ENCRYPTION", "none")))
            .build()) {
      app.run(
          () ->
              assertThatThrownBy(
                      () -> Mail.to("a@b.c").send(MailMessage.create().subject("s").text("t")))
                  .isInstanceOf(MailException.class));
    }
  }
}
