package dev.seroni.notification;

import dev.seroni.foundation.AfterCommit;
import dev.seroni.foundation.BootContext;
import dev.seroni.foundation.ServiceKey;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Routes and delivers [Notification]s across registered [NotificationChannel]s (`mail`, `slack`,
/// `database`, and custom channels), supporting [AfterCommitNotification] deferral and
/// [NotificationFake].
public final class NotificationManager {

  public static final ServiceKey<NotificationManager> KEY = ServiceKey.create("notifications");

  private final ConcurrentHashMap<String, NotificationChannel> channels = new ConcurrentHashMap<>();
  private volatile @Nullable NotificationFake fake;

  public NotificationManager() {}

  public static NotificationManagerBuilder builder() {
    return new NotificationManagerBuilder();
  }

  public static NotificationManager boot(BootContext ctx) {
    NotificationManager manager = new NotificationManager();
    manager.register("mail", MailNotificationChannel.INSTANCE);
    String slackUrl = ctx.config().string("slack.webhook_url", "");
    manager.register("slack", new SlackNotificationChannel(slackUrl));
    manager.register("sms", SmsNotificationChannel.fromConfig(ctx.config()));
    manager.register("database", new MemoryNotificationChannel(ctx.clock()));
    return manager;
  }

  public NotificationManager register(String name, NotificationChannel channel) {
    channels.put(name, channel);
    return this;
  }

  public NotificationChannel channel(String name) {
    NotificationChannel ch = channels.get(name);
    if (ch == null) {
      throw new IllegalStateException(
          "notification channel '" + name + "' is not configured (available: " + channels.keySet() + ")");
    }
    return ch;
  }

  public void send(Notifiable recipient, Notification notification) {
    boolean afterCommit = notification instanceof AfterCommitNotification;
    deliver(recipient, notification, afterCommit);
  }

  public void send(Collection<? extends Notifiable> recipients, Notification notification) {
    for (Notifiable r : recipients) {
      send(r, notification);
    }
  }

  public void sendAfterCommit(Notifiable recipient, Notification notification) {
    deliver(recipient, notification, true);
  }

  public void sendNow(Notifiable recipient, Notification notification) {
    deliver(recipient, notification, false);
  }

  private void deliver(Notifiable recipient, Notification notification, boolean afterCommit) {
    List<String> targetChannels = List.copyOf(notification.via(recipient));
    if (targetChannels.isEmpty()) {
      return;
    }
    NotificationFake activeFake = fake;
    if (activeFake != null) {
      SentNotification record = new SentNotification(recipient, notification, targetChannels);
      if (afterCommit && AfterCommit.isActive()) {
        AfterCommit.runOrDefer(() -> activeFake.record(record));
      } else {
        activeFake.record(record);
      }
      return;
    }

    Runnable action = () -> {
      for (String channelName : targetChannels) {
        channel(channelName).send(recipient, notification);
      }
    };
    if (afterCommit && AfterCommit.isActive()) {
      AfterCommit.runOrDefer(action);
    } else {
      action.run();
    }
  }

  void installFake(@Nullable NotificationFake notificationFake) {
    this.fake = notificationFake;
  }
}
