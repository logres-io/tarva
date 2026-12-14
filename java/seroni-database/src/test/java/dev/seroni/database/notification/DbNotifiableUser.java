package dev.seroni.database.notification;

import dev.seroni.ValueBased;
import dev.seroni.notification.Notifiable;
import org.jspecify.annotations.Nullable;

@ValueBased
record DbNotifiableUser(String id, String email) implements Notifiable {

  @Override
  public String notifiableType() {
    return "User";
  }

  @Override
  public String notifiableId() {
    return id;
  }

  @Override
  public @Nullable String routeNotificationFor(String channel) {
    return "mail".equals(channel) ? email : null;
  }
}
