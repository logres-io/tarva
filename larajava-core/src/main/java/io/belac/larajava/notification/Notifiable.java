package io.belac.larajava.notification;

import org.jspecify.annotations.Nullable;

/// A recipient that can receive [Notification] deliveries across one or more channels.
public interface Notifiable {

  /// Logical entity type stored with database notifications (defaults to simple class name).
  default String notifiableType() {
    return getClass().getSimpleName();
  }

  /// Stable entity identifier (for example user ID).
  String notifiableId();

  /// Returns the routing target for `channel` (for example email address for `"mail"`, webhook URL
  /// for `"slack"`), or `null` if unroutable.
  @Nullable String routeNotificationFor(String channel);
}
