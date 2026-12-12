package io.belac.larajava.database.notification;

import io.belac.larajava.database.schema.Schema;

/// Schema helper creating the `notifications` table for [DatabaseNotificationChannel].
public final class NotificationSchema {

  public static final String DEFAULT_TABLE = "notifications";

  private NotificationSchema() {}

  public static void createTable() {
    createTable(DEFAULT_TABLE);
  }

  public static void createTable(String table) {
    Schema.create(table, t -> {
      t.string("id").primary();
      t.string("type");
      t.string("notifiable_type");
      t.string("notifiable_id");
      t.text("data");
      t.bigInteger("read_at_ms").nullable();
      t.bigInteger("created_at_ms").index();
      t.index("notifiable_type", "notifiable_id");
    });
  }
}
