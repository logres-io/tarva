package dev.tarva.mail;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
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
}
