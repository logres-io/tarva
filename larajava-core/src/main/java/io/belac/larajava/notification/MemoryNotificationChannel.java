package io.belac.larajava.notification;

import io.belac.larajava.json.Json;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// In-memory `"database"` [NotificationChannel] storing notifications for apps/tests without SQL.
public final class MemoryNotificationChannel implements NotificationChannel {

  private final InstantSource clock;
  private final Object monitor = new Object();
  private final List<StoredNotification> notifications = new ArrayList<>();

  public MemoryNotificationChannel(InstantSource clock) {
    this.clock = clock;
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
    StoredNotification record = new StoredNotification(
        UUID.randomUUID().toString(),
        notification.notificationType(),
        recipient.notifiableType(),
        recipient.notifiableId(),
        Json.string(data),
        null,
        clock.instant());
    synchronized (monitor) {
      notifications.addFirst(record);
    }
  }

  public List<StoredNotification> forNotifiable(Notifiable recipient) {
    List<StoredNotification> out = new ArrayList<>();
    synchronized (monitor) {
      for (StoredNotification n : notifications) {
        if (matches(n, recipient)) {
          out.add(n);
        }
      }
    }
    return List.copyOf(out);
  }

  public List<StoredNotification> unreadFor(Notifiable recipient) {
    List<StoredNotification> out = new ArrayList<>();
    synchronized (monitor) {
      for (StoredNotification n : notifications) {
        if (matches(n, recipient) && n.isUnread()) {
          out.add(n);
        }
      }
    }
    return List.copyOf(out);
  }

  public boolean markAsRead(String id) {
    Instant now = clock.instant();
    synchronized (monitor) {
      for (int i = 0; i < notifications.size(); i++) {
        StoredNotification n = notifications.get(i);
        if (n.id().equals(id)) {
          notifications.set(
              i,
              new StoredNotification(
                  n.id(), n.type(), n.notifiableType(), n.notifiableId(), n.dataJson(), now, n.createdAt()));
          return true;
        }
      }
    }
    return false;
  }

  public long markAllAsRead(Notifiable recipient) {
    Instant now = clock.instant();
    long updated = 0;
    synchronized (monitor) {
      for (int i = 0; i < notifications.size(); i++) {
        StoredNotification n = notifications.get(i);
        if (matches(n, recipient) && n.isUnread()) {
          notifications.set(
              i,
              new StoredNotification(
                  n.id(), n.type(), n.notifiableType(), n.notifiableId(), n.dataJson(), now, n.createdAt()));
          updated++;
        }
      }
    }
    return updated;
  }

  private static boolean matches(StoredNotification n, Notifiable recipient) {
    return n.notifiableType().equals(recipient.notifiableType())
        && n.notifiableId().equals(recipient.notifiableId());
  }
}
