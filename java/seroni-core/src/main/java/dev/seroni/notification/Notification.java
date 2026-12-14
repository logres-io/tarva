package dev.seroni.notification;

import dev.seroni.mail.MailMessage;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A multi-channel notification specifying which channels to deliver on and how to format each
/// channel's representation.
public interface Notification {

  /// Returns the channel names to send through for `recipient` (e.g., `"mail"`, `"database"`,
  /// `"slack"`).
  List<String> via(Notifiable recipient);

  /// Logical notification type identifier persisted for database notifications.
  default String notificationType() {
    return getClass().getName();
  }

  default @Nullable MailMessage toMail(Notifiable recipient) {
    return null;
  }

  default @Nullable Map<String, Object> toDatabase(Notifiable recipient) {
    return null;
  }

  default @Nullable SlackMessage toSlack(Notifiable recipient) {
    return null;
  }

  default @Nullable SmsMessage toSms(Notifiable recipient) {
    return null;
  }
}
