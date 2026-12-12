package io.belac.larajava.notification;

import io.belac.larajava.foundation.Application;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/// Per-application notification fake for tests, matching Laravel's `Notification::fake()`.
/// Restores real delivery on [#close()].
public final class NotificationFake implements AutoCloseable {

  private final NotificationManager manager;
  private final CopyOnWriteArrayList<SentNotification> recorded = new CopyOnWriteArrayList<>();

  private NotificationFake(NotificationManager manager) {
    this.manager = manager;
    manager.installFake(this);
  }

  public static NotificationFake on(Application app) {
    NotificationManager[] holder = new NotificationManager[1];
    app.run(() -> holder[0] = NotificationManager.KEY.get());
    return new NotificationFake(holder[0]);
  }

  void record(SentNotification sent) {
    recorded.add(sent);
  }

  public List<SentNotification> all() {
    return List.copyOf(recorded);
  }

  public <N extends Notification> List<N> sent(Class<N> type) {
    List<N> out = new ArrayList<>();
    for (SentNotification s : recorded) {
      if (type.isInstance(s.notification())) {
        out.add(type.cast(s.notification()));
      }
    }
    return List.copyOf(out);
  }

  public <N extends Notification> void assertSentTo(Notifiable recipient, Class<N> type) {
    for (SentNotification s : recorded) {
      if (sameRecipient(s.recipient(), recipient) && type.isInstance(s.notification())) {
        return;
      }
    }
    throw new AssertionError(
        "expected notification " + type.getSimpleName() + " to be sent to " + recipient.notifiableId());
  }

  public <N extends Notification> void assertSentTo(
      Notifiable recipient, Class<N> type, Predicate<N> predicate) {
    for (SentNotification s : recorded) {
      if (sameRecipient(s.recipient(), recipient)
          && type.isInstance(s.notification())
          && predicate.test(type.cast(s.notification()))) {
        return;
      }
    }
    throw new AssertionError(
        "expected notification "
            + type.getSimpleName()
            + " matching predicate to be sent to "
            + recipient.notifiableId());
  }

  public <N extends Notification> void assertSentOnChannel(
      Notifiable recipient, Class<N> type, String channel) {
    for (SentNotification s : recorded) {
      if (sameRecipient(s.recipient(), recipient)
          && type.isInstance(s.notification())
          && s.channels().contains(channel)) {
        return;
      }
    }
    throw new AssertionError(
        "expected notification "
            + type.getSimpleName()
            + " to be sent on channel '"
            + channel
            + "' to "
            + recipient.notifiableId());
  }

  public <N extends Notification> void assertSentToTimes(
      Notifiable recipient, Class<N> type, int expected) {
    int count = 0;
    for (SentNotification s : recorded) {
      if (sameRecipient(s.recipient(), recipient) && type.isInstance(s.notification())) {
        count++;
      }
    }
    if (count != expected) {
      throw new AssertionError(
          "expected "
              + type.getSimpleName()
              + " sent "
              + expected
              + " times to "
              + recipient.notifiableId()
              + ", got "
              + count);
    }
  }

  public <N extends Notification> void assertNotSentTo(Notifiable recipient, Class<N> type) {
    for (SentNotification s : recorded) {
      if (sameRecipient(s.recipient(), recipient) && type.isInstance(s.notification())) {
        throw new AssertionError(
            "expected " + type.getSimpleName() + " not to be sent to " + recipient.notifiableId());
      }
    }
  }

  public void assertNothingSent() {
    if (!recorded.isEmpty()) {
      throw new AssertionError("expected no notifications sent, got " + recorded.size());
    }
  }

  private static boolean sameRecipient(Notifiable a, Notifiable b) {
    return a.notifiableType().equals(b.notifiableType())
        && a.notifiableId().equals(b.notifiableId());
  }

  @Override
  public void close() {
    manager.installFake(null);
  }
}
