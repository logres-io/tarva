package dev.seroni.notification;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// SMS notification payload returned by [Notification#toSms(Notifiable)].
@ValueBased
public record SmsMessage(String body, @Nullable String from) {

  public static SmsMessage of(String body) {
    return new SmsMessage(body, null);
  }

  public SmsMessage from(String sender) {
    return new SmsMessage(body, sender);
  }
}
