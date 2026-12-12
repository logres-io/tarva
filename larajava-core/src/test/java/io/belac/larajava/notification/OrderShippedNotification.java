package io.belac.larajava.notification;

import io.belac.larajava.ValueBased;
import io.belac.larajava.mail.MailMessage;
import java.util.List;
import java.util.Map;

@ValueBased
record OrderShippedNotification(long orderId, String trackingCode)
    implements Notification, AfterCommitNotification {

  @Override
  public List<String> via(Notifiable recipient) {
    return List.of("mail", "database", "slack");
  }

  @Override
  public MailMessage toMail(Notifiable recipient) {
    return MailMessage.create()
        .subject("Order #" + orderId + " shipped")
        .text("Tracking: " + trackingCode);
  }

  @Override
  public Map<String, Object> toDatabase(Notifiable recipient) {
    return Map.of("order_id", orderId, "tracking_code", trackingCode);
  }

  @Override
  public SlackMessage toSlack(Notifiable recipient) {
    return SlackMessage.of("Order #" + orderId + " shipped (" + trackingCode + ")")
        .toChannel("#orders")
        .asUser("LarajavaBot");
  }
}
