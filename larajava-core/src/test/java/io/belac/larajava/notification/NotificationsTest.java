package io.belac.larajava.notification;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.AfterCommit;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.httpclient.HttpFake;
import io.belac.larajava.json.Json;
import io.belac.larajava.mail.ArrayMailer;
import io.belac.larajava.mail.Mail;
import io.belac.larajava.testing.MutableClock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class NotificationsTest {

  @Test
  void deliversAcrossMailDatabaseAndSlackChannelsAndSupportsOnDemandRoutes() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "MAIL_MAILER", "array",
            "SLACK_WEBHOOK_URL", "https://hooks.slack.test/default")))
        .withClock(clock)
        .build();

    try (app) {
      HttpFake http = HttpFake.on(app);
      http.respond("https://hooks.slack.test/*", HttpFake.text("ok"));

      TestNotifiableUser alice = new TestNotifiableUser("42", "alice@example.com", null);
      app.run(() -> Notify.send(alice, new OrderShippedNotification(7, "TRK-999")));

      app.run(() -> {
        // Mail delivered
        ArrayMailer array = (ArrayMailer) Mail.manager().mailer("array");
        assertThat(array.sent()).hasSize(1);
        assertThat(array.sent().getFirst().email().subject()).isEqualTo("Order #7 shipped");
        assertThat(array.sent().getFirst().email().hasRecipient("alice@example.com")).isTrue();

        // Memory database channel persisted & supports read/unread
        MemoryNotificationChannel db =
            (MemoryNotificationChannel) Notify.manager().channel("database");
        List<StoredNotification> unread = db.unreadFor(alice);
        assertThat(unread).hasSize(1);
        assertThat(unread.getFirst().dataJson()).contains("TRK-999");
        assertThat(db.markAsRead(unread.getFirst().id())).isTrue();
        assertThat(db.unreadFor(alice)).isEmpty();
        assertThat(db.forNotifiable(alice)).hasSize(1);
      });

      // Slack webhook received expected JSON payload
      assertThat(http.recorded()).hasSize(1);
      JsonNode slackBody = Json.tree(http.recorded().getFirst().request().body());
      assertThat(slackBody.get("text").asString()).contains("TRK-999");
      assertThat(slackBody.get("channel").asString()).isEqualTo("#orders");

      // On-demand anonymous routing
      app.run(() -> Notify.route("mail", "ops@example.com")
          .route("slack", "https://hooks.slack.test/ops")
          .send(new OrderShippedNotification(8, "TRK-OPS")));
      assertThat(http.recorded()).hasSize(2);
      assertThat(http.recorded().get(1).request().url()).isEqualTo("https://hooks.slack.test/ops");
    }
  }

  @Test
  void notificationFakeInterceptsRespectsAfterCommitAndRestoresOnClose() {
    Application app = Application.configure(Env.of(Map.of("MAIL_MAILER", "array"))).build();
    TestNotifiableUser alice = new TestNotifiableUser("1", "alice@example.com", null);
    TestNotifiableUser bob = new TestNotifiableUser("2", "bob@example.com", null);

    try (app) {
      try (NotificationFake fake = NotificationFake.on(app)) {
        fake.assertNothingSent();
        app.run(() -> Notify.send(alice, new OrderShippedNotification(10, "A1")));

        fake.assertSentTo(alice, OrderShippedNotification.class);
        fake.assertSentTo(alice, OrderShippedNotification.class, n -> n.orderId() == 10);
        fake.assertSentOnChannel(alice, OrderShippedNotification.class, "mail");
        fake.assertSentOnChannel(alice, OrderShippedNotification.class, "database");
        fake.assertSentToTimes(alice, OrderShippedNotification.class, 1);
        fake.assertNotSentTo(bob, OrderShippedNotification.class);

        // AfterCommitNotification rolled back -> never recorded
        List<Runnable> deferred = new ArrayList<>();
        app.run(() -> ScopedValue.where(AfterCommit.HOOK, deferred::add).run(() ->
            Notify.send(bob, new OrderShippedNotification(11, "B1"))));
        fake.assertNotSentTo(bob, OrderShippedNotification.class);
        assertThat(deferred).hasSize(1);
        deferred.forEach(Runnable::run);
        fake.assertSentTo(bob, OrderShippedNotification.class);
      }
    }
  }
}
