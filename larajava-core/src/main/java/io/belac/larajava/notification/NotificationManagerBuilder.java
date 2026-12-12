package io.belac.larajava.notification;

import io.belac.larajava.foundation.BootContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/// Fluent builder for registering custom [NotificationChannel]s at application boot.
public final class NotificationManagerBuilder {

  private final Map<String, Function<BootContext, NotificationChannel>> channels =
      new LinkedHashMap<>();

  NotificationManagerBuilder() {}

  public NotificationManagerBuilder channel(
      String name, Function<BootContext, NotificationChannel> factory) {
    channels.put(name, factory);
    return this;
  }

  public NotificationManagerBuilder channel(NotificationChannel channel) {
    channels.put(channel.channelName(), ctx -> channel);
    return this;
  }

  public Function<BootContext, NotificationManager> boot() {
    Map<String, Function<BootContext, NotificationChannel>> snapshot = Map.copyOf(channels);
    return ctx -> {
      NotificationManager manager = NotificationManager.boot(ctx);
      for (Map.Entry<String, Function<BootContext, NotificationChannel>> entry : snapshot.entrySet()) {
        manager.register(entry.getKey(), entry.getValue().apply(ctx));
      }
      return manager;
    };
  }
}
