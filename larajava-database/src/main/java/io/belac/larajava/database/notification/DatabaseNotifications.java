package io.belac.larajava.database.notification;

import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.notification.NotificationChannel;
import io.belac.larajava.notification.NotificationManager;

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
