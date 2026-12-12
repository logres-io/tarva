package io.belac.larajava.notification;

import io.belac.larajava.ValueBased;
import java.util.List;

/// Captured notification dispatch recorded by [NotificationFake].
@ValueBased
public record SentNotification(
    Notifiable recipient, Notification notification, List<String> channels) {

  public SentNotification {
    channels = List.copyOf(channels);
  }
}
