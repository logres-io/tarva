package dev.tarva.database.notification;

import dev.tarva.database.Database;
import dev.tarva.foundation.BootContext;
import dev.tarva.notification.NotificationChannel;
import dev.tarva.notification.NotificationManager;

/// Boot helpers wiring [DatabaseNotificationChannel] into [NotificationManager].
public final class DatabaseNotifications {

  private DatabaseNotifications() {}

  public static NotificationChannel channel(BootContext ctx) {
    Database db = ctx.service(Database.KEY);
    String table = ctx.config().string("db.notifications.table", NotificationSchema.DEFAULT_TABLE);
    return new DatabaseNotificationChannel(db, ctx.clock(), table);
  }

  public static NotificationManager boot(BootContext ctx) {
    return NotificationManager.builder()
        .channel("database", DatabaseNotifications::channel)
        .boot()
        .apply(ctx);
  }
}
