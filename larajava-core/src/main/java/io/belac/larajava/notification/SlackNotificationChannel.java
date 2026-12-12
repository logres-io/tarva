package io.belac.larajava.notification;

import io.belac.larajava.httpclient.ClientResponse;
import io.belac.larajava.httpclient.Http;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Delivers [Notification#toSlack(Notifiable)] to a Slack incoming webhook URL via [Http].
public final class SlackNotificationChannel implements NotificationChannel {

  private final @Nullable String defaultWebhookUrl;

  public SlackNotificationChannel(@Nullable String defaultWebhookUrl) {
    this.defaultWebhookUrl =
        defaultWebhookUrl == null || defaultWebhookUrl.isBlank() ? null : defaultWebhookUrl;
  }

  @Override
  public String channelName() {
    return "slack";
  }

  @Override
  public void send(Notifiable recipient, Notification notification) {
    SlackMessage msg = notification.toSlack(recipient);
    if (msg == null) {
      return;
    }
    String url = recipient.routeNotificationFor("slack");
    if (url == null || url.isBlank()) {
      url = defaultWebhookUrl;
    }
    if (url == null || url.isBlank()) {
      throw new NotificationException("no Slack webhook URL configured or routed for recipient");
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("text", msg.text());
    if (msg.channel() != null) {
      payload.put("channel", msg.channel());
    }
    if (msg.username() != null) {
      payload.put("username", msg.username());
    }
    if (msg.iconEmoji() != null) {
      payload.put("icon_emoji", msg.iconEmoji());
    }
    if (!msg.blocks().isEmpty()) {
      payload.put("blocks", msg.blocks());
    }
    ClientResponse response = Http.redactUrl().json(payload).post(url);
    if (!response.successful()) {
      throw new NotificationException(
          "Slack webhook returned HTTP " + response.status() + ": " + response.text());
    }
  }
}
