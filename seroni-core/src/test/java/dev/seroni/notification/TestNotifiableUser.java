package dev.seroni.notification;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
record TestNotifiableUser(String id, String email, @Nullable String slackUrl)
    implements Notifiable {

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
    return switch (channel) {
      case "mail" -> email;
      case "slack" -> slackUrl;
      default -> null;
    };
  }
}
