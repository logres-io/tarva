package io.belac.larajava.notification;

import java.util.Collection;

/// Static facade forwarding to the active [NotificationManager], matching Laravel's `Notification::`
/// facade.
public final class Notify {

  private Notify() {}

  public static NotificationManager manager() {
    return NotificationManager.KEY.get();
  }

  public static void send(Notifiable recipient, Notification notification) {
    manager().send(recipient, notification);
  }

  public static void send(Collection<? extends Notifiable> recipients, Notification notification) {
    manager().send(recipients, notification);
  }

  public static void sendAfterCommit(Notifiable recipient, Notification notification) {
    manager().sendAfterCommit(recipient, notification);
  }

  public static void sendNow(Notifiable recipient, Notification notification) {
    manager().sendNow(recipient, notification);
  }

  public static AnonymousNotifiable route(String channel, String target) {
    return AnonymousNotifiable.of(channel, target);
  }
}
