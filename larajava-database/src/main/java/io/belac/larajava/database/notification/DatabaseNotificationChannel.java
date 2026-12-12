package io.belac.larajava.database.notification;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.Values;
import io.belac.larajava.json.Json;
import io.belac.larajava.notification.Notifiable;
import io.belac.larajava.notification.Notification;
import io.belac.larajava.notification.NotificationChannel;
import io.belac.larajava.notification.StoredNotification;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// Database-backed `"database"` [NotificationChannel] persisting notifications in the
/// `notifications` table with read/unread tracking.
public final class DatabaseNotificationChannel implements NotificationChannel {

  private final Database db;
  private final InstantSource clock;
  private final String table;

  public DatabaseNotificationChannel(Database db, InstantSource clock) {
    this(db, clock, NotificationSchema.DEFAULT_TABLE);
  }

  public DatabaseNotificationChannel(Database db, InstantSource clock, String table) {
    this.db = db;
    this.clock = clock;
    this.table = table;
  }

  @Override
  public String channelName() {
    return "database";
  }

  @Override
  public void send(Notifiable recipient, Notification notification) {
    Map<String, Object> data = notification.toDatabase(recipient);
    if (data == null) {
      return;
    }
    long nowMs = clock.instant().toEpochMilli();
    db.table(table)
        .insert(
            Values.of(
                    "id", UUID.randomUUID().toString(),
                    "type", notification.notificationType(),
                    "notifiable_type", recipient.notifiableType(),
                    "notifiable_id", recipient.notifiableId(),
                    "data", Json.string(data))
                .with("read_at_ms", null)
                .with("created_at_ms", nowMs));
  }

  public List<StoredNotification> forNotifiable(Notifiable recipient) {
    return db.table(table)
        .select("id", "type", "notifiable_type", "notifiable_id", "data", "read_at_ms", "created_at_ms")
        .whereEq("notifiable_type", recipient.notifiableType())
        .whereEq("notifiable_id", recipient.notifiableId())
        .orderByDesc("created_at_ms")
        .get(DatabaseNotificationChannel::mapRow);
  }

  public List<StoredNotification> unreadFor(Notifiable recipient) {
    return db.table(table)
        .select("id", "type", "notifiable_type", "notifiable_id", "data", "read_at_ms", "created_at_ms")
        .whereEq("notifiable_type", recipient.notifiableType())
        .whereEq("notifiable_id", recipient.notifiableId())
        .whereNull("read_at_ms")
        .orderByDesc("created_at_ms")
        .get(DatabaseNotificationChannel::mapRow);
  }

  public boolean markAsRead(String id) {
    return db.table(table)
            .whereEq("id", id)
            .whereNull("read_at_ms")
            .update(Values.of("read_at_ms", clock.instant().toEpochMilli()))
        > 0;
  }

  public long markAllAsRead(Notifiable recipient) {
    return db.table(table)
        .whereEq("notifiable_type", recipient.notifiableType())
        .whereEq("notifiable_id", recipient.notifiableId())
        .whereNull("read_at_ms")
        .update(Values.of("read_at_ms", clock.instant().toEpochMilli()));
  }

  public boolean delete(String id) {
    return db.table(table).whereEq("id", id).delete() > 0;
  }

  private static StoredNotification mapRow(Row row) {
    Long readAtMs = row.longOrNull("read_at_ms");
    return new StoredNotification(
        row.string("id"),
        row.string("type"),
        row.string("notifiable_type"),
        row.string("notifiable_id"),
        row.string("data"),
        readAtMs == null ? null : Instant.ofEpochMilli(readAtMs),
        Instant.ofEpochMilli(row.longValue("created_at_ms")));
  }
}
