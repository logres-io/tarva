package dev.seroni.database.notification;

import dev.seroni.database.Database;
import dev.seroni.foundation.BootContext;
import dev.seroni.notification.NotificationChannel;
import dev.seroni.notification.NotificationManager;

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
