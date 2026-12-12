package io.belac.larajava.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.AfterCommit;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.httpclient.HttpFake;
import io.belac.larajava.json.Json;
import io.belac.larajava.queue.QueueWorker;
import io.belac.larajava.testing.MutableClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MailTest {

  @Test
  void arrayLogAndDiscardMailersSendMessagesWithDefaultFrom() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "APP_NAME", "Acme",
            "MAIL_MAILER", "array",
            "MAIL_FROM_ADDRESS", "no-reply@acme.test")))
        .withClock(clock)
        .build();

    try (app) {
      app.run(() -> {
        SentMessage sent = Mail.to("alice@example.com").send(new WelcomeMailable("Alice", "https://acme.test/v"));
        assertThat(sent.mailer()).isEqualTo("array");
        assertThat(sent.sentAt()).isEqualTo(Instant.parse("2026-12-12T10:00:00Z"));
        assertThat(sent.email().from().email()).isEqualTo("no-reply@acme.test");
        assertThat(sent.email().from().name()).isEqualTo("Acme");

        ArrayMailer array = (ArrayMailer) Mail.manager().mailer("array");
        assertThat(array.sent()).hasSize(1);
        assertThat(array.sent().getFirst().email().subject()).isEqualTo("Welcome, Alice");

        SentMessage logSent = Mail.mailer("log").to("bob@example.com")
            .send(Mail.message().subject("Ping").text("hello"));
        assertThat(logSent.mailer()).isEqualTo("log");

        SentMessage discarded = Mail.mailer("discard").to("carol@example.com")
            .send(Mail.message().subject("Drop").text("drop"));
        assertThat(discarded.mailer()).isEqualTo("discard");
      });
    }
  }

  @Test
  void resendMailerPostsExpectedJsonAndHandlesApiErrors() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "MAIL_MAILER", "resend",
            "MAIL_FROM_ADDRESS", "hello@acme.test",
            "MAIL_FROM_NAME", "Acme",
            "RESEND_API_KEY", "re_test_123")))
        .withClock(clock)
        .build();

    try (app) {
      HttpFake http = HttpFake.on(app);
      http.respond("https://api.resend.com/emails", HttpFake.json(Map.of("id", "re_msg_42")));

      SentMessage[] holder = new SentMessage[1];
      app.run(() -> holder[0] = Mail.to("alice@example.com")
          .cc("cc@example.com")
          .send(new InvoiceMailable(99, "PDF-DATA")));

      assertThat(holder[0].messageId()).isEqualTo("re_msg_42");
      assertThat(http.recorded()).hasSize(1);
      var req = http.recorded().getFirst().request();
      assertThat(req.headers().get("Authorization")).isEqualTo("Bearer re_test_123");
      JsonNode json = Json.tree(req.body());
      assertThat(json.get("from").asString()).isEqualTo("\"Acme\" <hello@acme.test>");
      assertThat(json.get("subject").asString()).isEqualTo("Invoice #99");
      assertThat(json.get("attachments").get(0).get("filename").asString()).isEqualTo("invoice-99.pdf");
    }

    // Error response throws MailException
    Application failApp = Application.configure(Env.of(Map.of(
            "MAIL_MAILER", "resend",
            "RESEND_API_KEY", "re_bad")))
        .build();
    try (failApp) {
      HttpFake http = HttpFake.on(failApp);
      http.respond("https://api.resend.com/emails", HttpFake.status(422).withBody("invalid recipient"));
      assertThatThrownBy(() -> failApp.run(() ->
          Mail.to("bad@example.com").send(Mail.message().subject("Test").text("hi"))))
          .isInstanceOf(MailException.class)
          .hasMessageContaining("422");
    }
  }

  @Test
  void sesMailerSignsWithSigV4ForSimpleAndRawMimeAndFailoverFallsBack() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "MAIL_MAILER", "ses",
            "MAIL_FROM_ADDRESS", "no-reply@acme.test",
            "MAIL_FAILOVER_MAILERS", "resend,array",
            "RESEND_API_KEY", "re_down",
            "AWS_ACCESS_KEY_ID", "AKIA_TEST",
            "AWS_SECRET_ACCESS_KEY", "SECRET_TEST",
            "AWS_REGION", "eu-west-1")))
        .withClock(clock)
        .build();

    try (app) {
      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://email.eu-west-1.amazonaws.com/v2/email/outbound-emails",
          HttpFake.json(Map.of("MessageId", "ses-msg-1")));
      http.respond("https://api.resend.com/emails", HttpFake.status(503).withBody("service unavailable"));

      // Simple HTML+text email
      SentMessage[] simple = new SentMessage[1];
      app.run(() -> simple[0] = Mail.to("alice@example.com")
          .send(new WelcomeMailable("Alice", "https://acme.test/go")));
      assertThat(simple[0].messageId()).isEqualTo("ses-msg-1");
      var req1 = http.recorded().getFirst().request();
      assertThat(req1.headers().get("Authorization"))
          .startsWith("AWS4-HMAC-SHA256 Credential=AKIA_TEST/20261212/eu-west-1/ses/aws4_request");
      JsonNode body1 = Json.tree(req1.body());
      assertThat(body1.get("Content").has("Simple")).isTrue();

      // Attachment email uses Raw MIME
      app.run(() -> Mail.to("alice@example.com").send(new InvoiceMailable(5, "PDF-BYTES")));
      var req2 = http.recorded().get(1).request();
      JsonNode body2 = Json.tree(req2.body());
      assertThat(body2.get("Content").has("Raw")).isTrue();

      // Failover falls back from failing Resend to ArrayMailer
      SentMessage[] fallback = new SentMessage[1];
      app.run(() -> fallback[0] = Mail.mailer("failover")
          .to("bob@example.com")
          .send(Mail.message().subject("Fallback").text("works")));
      assertThat(fallback[0].mailer()).isEqualTo("array");
      app.run(() -> {
        ArrayMailer array = (ArrayMailer) Mail.manager().mailer("array");
        assertThat(array.sent()).hasSize(1);
      });
    }
  }

  @Test
  void queuedMailDeliversAsynchronouslyWithAttachmentsAndAfterCommit() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "MAIL_MAILER", "array",
            "QUEUE_CONNECTION", "memory")))
        .withClock(clock)
        .build();

    try (app) {
      app.run(() -> Mail.to("alice@example.com")
          .later(Duration.ofSeconds(30), new InvoiceMailable(77, "HELLO-PDF")));

      app.run(() -> {
        ArrayMailer array = (ArrayMailer) Mail.manager().mailer("array");
        assertThat(array.sent()).isEmpty();
      });

      QueueWorker worker = QueueWorker.of(app);
      assertThat(worker.processNext()).isFalse();

      clock.advance(Duration.ofSeconds(30));
      assertThat(worker.processNext()).isTrue();

      app.run(() -> {
        ArrayMailer array = (ArrayMailer) Mail.manager().mailer("array");
        assertThat(array.sent()).hasSize(1);
        Email delivered = array.sent().getFirst().email();
        assertThat(delivered.subject()).isEqualTo("Invoice #77");
        assertThat(delivered.attachments()).hasSize(1);
        assertThat(new String(delivered.attachments().getFirst().data(), StandardCharsets.UTF_8))
            .isEqualTo("HELLO-PDF");
      });
    }
  }

  @Test
  void mailFakeInterceptsSentAndQueuedMailAndRespectsAfterCommit() {
    Application app = Application.configure(Env.of(Map.of("MAIL_MAILER", "array"))).build();

    try (app) {
      try (MailFake fake = MailFake.on(app)) {
        fake.assertNothingSent();
        fake.assertNothingQueued();

        app.run(() -> {
          Mail.to("alice@example.com").send(new WelcomeMailable("Alice", "https://acme.test/1"));
          Mail.to("bob@example.com").queue(new InvoiceMailable(12, "PDF"));
        });

        fake.assertSent(WelcomeMailable.class);
        fake.assertSent(WelcomeMailable.class, m -> m.name().equals("Alice"));
        fake.assertSentTo("alice@example.com", WelcomeMailable.class);
        fake.assertSentTimes(WelcomeMailable.class, 1);
        fake.assertNotSent(InvoiceMailable.class);
        fake.assertQueued(InvoiceMailable.class, m -> m.invoiceId() == 12);
        fake.assertQueuedTo("bob@example.com", InvoiceMailable.class);

        // Rolled-back transaction discards queued mail in MailFake
        List<Runnable> rolledBack = new ArrayList<>();
        app.run(() -> ScopedValue.where(AfterCommit.HOOK, rolledBack::add).run(() ->
            Mail.to("ghost@example.com").queue(new WelcomeMailable("Ghost", "https://acme.test/x"))));
        fake.assertNotQueued(WelcomeMailable.class);
      }

      // After close, real delivery resumes
      app.run(() -> {
        Mail.to("real@example.com").send(Mail.message().subject("Real").text("ok"));
        ArrayMailer array = (ArrayMailer) Mail.manager().mailer("array");
        assertThat(array.sent()).hasSize(1);
      });
    }
  }
}
