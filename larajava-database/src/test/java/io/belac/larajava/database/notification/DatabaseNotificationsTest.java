package io.belac.larajava.database.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.notification.NotificationManager;
import io.belac.larajava.notification.Notify;
import io.belac.larajava.notification.StoredNotification;
import io.belac.larajava.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseNotificationsTest {

  @TempDir
  Path tempDir;

  @Test
  void persistsDatabaseNotificationsWithReadStateAndTransactionAfterCommit() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", "sqlite:" + tempDir.resolve("notifications.db"))))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .withServices(NotificationManager.KEY, DatabaseNotifications::boot)
        .build();

    try (app) {
      app.run(NotificationSchema::createTable);
      DbNotifiableUser alice = new DbNotifiableUser("1", "alice@example.com");

      // Rolled-back TX discards AfterCommitNotification
      assertThatThrownBy(() -> app.call(() -> {
        DB.transaction(() -> {
          Notify.send(alice, new DbInvoicePaidNotification(1, 500));
          throw new IllegalStateException("rollback");
        });
        return null;
      })).hasMessage("rollback");

      app.run(() -> {
        DatabaseNotificationChannel ch =
            (DatabaseNotificationChannel) Notify.manager().channel("database");
        assertThat(ch.forNotifiable(alice)).isEmpty();
      });

      // Committed TXs persist two notifications after commit (not visible before commit)
      app.call(() -> {
        DB.transaction(() -> {
          Notify.send(alice, new DbInvoicePaidNotification(10, 1000));
          DatabaseNotificationChannel ch =
              (DatabaseNotificationChannel) Notify.manager().channel("database");
          assertThat(ch.forNotifiable(alice)).isEmpty();
        });
        clock.advance(Duration.ofSeconds(1));
        DB.transaction(() -> Notify.send(alice, new DbInvoicePaidNotification(11, 2000)));
        return null;
      });

      app.run(() -> {
        DatabaseNotificationChannel ch =
            (DatabaseNotificationChannel) Notify.manager().channel("database");
        List<StoredNotification> unread = ch.unreadFor(alice);
        assertThat(unread).hasSize(2);
        assertThat(unread.getFirst().dataJson()).contains("2000");

        assertThat(ch.markAsRead(unread.getFirst().id())).isTrue();
        assertThat(ch.unreadFor(alice)).hasSize(1);
        assertThat(ch.markAllAsRead(alice)).isEqualTo(1);
        assertThat(ch.unreadFor(alice)).isEmpty();
        assertThat(ch.forNotifiable(alice)).hasSize(2);
        assertThat(ch.delete(unread.getFirst().id())).isTrue();
        assertThat(ch.forNotifiable(alice)).hasSize(1);
      });
    }
  }
}
