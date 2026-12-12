package io.belac.larajava.notification;

/// Delivery channel for [Notification]s (for example `"mail"`, `"slack"`, `"database"`).
public interface NotificationChannel {

  String channelName();

  void send(Notifiable recipient, Notification notification);
}
