package dev.tarva.notification;

import dev.tarva.config.Config;
import dev.tarva.httpclient.ClientResponse;
import dev.tarva.httpclient.Http;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Delivers [Notification#toSms(Notifiable)] via `twilio`, `vonage`, or `log` (`SMS_DRIVER`).
public final class SmsNotificationChannel implements NotificationChannel {

  private static final Logger LOG = LoggerFactory.getLogger(SmsNotificationChannel.class);

  private final String driver;
  private final @Nullable String defaultFrom;
  private final @Nullable String accountOrKey;
  private final @Nullable String tokenOrSecret;
  private final @Nullable String endpointOverride;

  public SmsNotificationChannel(
      String driver,
      @Nullable String defaultFrom,
      @Nullable String accountOrKey,
      @Nullable String tokenOrSecret,
      @Nullable String endpointOverride) {
    this.driver = driver.trim().toLowerCase(Locale.ROOT);
    this.defaultFrom = defaultFrom;
    this.accountOrKey = accountOrKey;
    this.tokenOrSecret = tokenOrSecret;
    this.endpointOverride = endpointOverride;
  }

  public static SmsNotificationChannel fromConfig(Config cfg) {
    String driver = cfg.string("sms.driver", "log").trim().toLowerCase(Locale.ROOT);
    if ("twilio".equals(driver)) {
      return new SmsNotificationChannel(
          "twilio",
          cfg.string("twilio.from", ""),
          cfg.string("twilio.account_sid", ""),
          cfg.string("twilio.auth_token", ""),
          cfg.string("twilio.endpoint", ""));
    }
    if ("vonage".equals(driver)) {
      return new SmsNotificationChannel(
          "vonage",
          cfg.string("vonage.from", ""),
          cfg.string("vonage.api_key", ""),
          cfg.string("vonage.api_secret", ""),
          cfg.string("vonage.endpoint", ""));
    }
    return new SmsNotificationChannel("log", cfg.string("sms.from", "Tarva"), null, null, null);
  }

  @Override
  public String channelName() {
    return "sms";
  }

  @Override
  public void send(Notifiable recipient, Notification notification) {
    SmsMessage msg = notification.toSms(recipient);
    if (msg == null) {
      return;
    }
    String to = recipient.routeNotificationFor("sms");
    if (to == null || to.isBlank()) {
      throw new NotificationException("recipient has no SMS phone number route");
    }
    String from = msg.from() != null && !msg.from().isBlank() ? msg.from() : defaultFrom;

    switch (driver) {
      case "twilio" -> sendTwilio(to, from, msg.body());
      case "vonage" -> sendVonage(to, from, msg.body());
      default ->
          LOG.atInfo()
              .setMessage("sms notification logged")
              .addKeyValue("to", to)
              .addKeyValue("from", from != null ? from : "")
              .addKeyValue("length", msg.body().length())
              .log();
    }
  }

  private void sendTwilio(String to, @Nullable String from, String body) {
    if (accountOrKey == null || accountOrKey.isBlank() || tokenOrSecret == null || tokenOrSecret.isBlank()) {
      throw new NotificationException("Twilio SMS requires TWILIO_ACCOUNT_SID and TWILIO_AUTH_TOKEN");
    }
    if (from == null || from.isBlank()) {
      throw new NotificationException("Twilio SMS requires a sender number (TWILIO_FROM)");
    }
    String url =
        endpointOverride != null && !endpointOverride.isBlank()
            ? endpointOverride
            : "https://api.twilio.com/2010-04-01/Accounts/" + accountOrKey + "/Messages.json";
    Map<String, String> form = new LinkedHashMap<>();
    form.put("To", to);
    form.put("From", from);
    form.put("Body", body);
    ClientResponse res = Http.basicAuth(accountOrKey, tokenOrSecret).form(form).post(url);
    if (!res.successful()) {
      throw new NotificationException("Twilio SMS failed with HTTP " + res.status());
    }
  }

  private void sendVonage(String to, @Nullable String from, String body) {
    if (accountOrKey == null || accountOrKey.isBlank() || tokenOrSecret == null || tokenOrSecret.isBlank()) {
      throw new NotificationException("Vonage SMS requires VONAGE_API_KEY and VONAGE_API_SECRET");
    }
    String url =
        endpointOverride != null && !endpointOverride.isBlank()
            ? endpointOverride
            : "https://rest.nexmo.com/sms/json";
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("api_key", accountOrKey);
    payload.put("api_secret", tokenOrSecret);
    payload.put("to", to);
    payload.put("from", from != null && !from.isBlank() ? from : "Tarva");
    payload.put("text", body);
    ClientResponse res = Http.acceptJson().json(payload).post(url);
    if (!res.successful()) {
      throw new NotificationException("Vonage SMS failed with HTTP " + res.status());
    }
    // Vonage answers 200 and gives the result of each part of the message.
    if (res.json(Map.class).get("messages") instanceof List<?> parts) {
      for (Object part : parts) {
        if (part instanceof Map<?, ?> result && !"0".equals(String.valueOf(result.get("status")))) {
          throw new NotificationException(
              "Vonage SMS failed with status " + result.get("status") + ": " + result.get("error-text"));
        }
      }
    }
  }
}
