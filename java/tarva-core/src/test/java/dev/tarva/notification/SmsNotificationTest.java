package dev.tarva.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.httpclient.FakeResponse;
import dev.tarva.httpclient.HttpFake;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class SmsNotificationTest {

  @Test
  void deliversSmsViaTwilioOverHttpClient() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "SMS_DRIVER", "twilio",
                        "TWILIO_ACCOUNT_SID", "AC123",
                        "TWILIO_AUTH_TOKEN", "tok-xyz",
                        "TWILIO_FROM", "+15550001111")))
            .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://api.twilio.com/2010-04-01/Accounts/AC123/Messages.json",
          FakeResponse.json(Map.of("sid", "SM999")));

      Notifiable user = Notify.route("sms", "+15559998888");
      app.run(() -> Notify.send(user, new OrderShippedSmsNotification("ORD-42")));

      assertThat(http.recorded()).hasSize(1);
      var req = http.recorded().getFirst().request();
      assertThat(req.headers().get("Authorization")).startsWith("Basic ");
      String form = new String(req.body(), StandardCharsets.UTF_8);
      assertThat(form).contains("To=%2B15559998888").contains("ORD-42");
    }
  }

  @Test
  void reportsAMessageThatVonageRefused() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "SMS_DRIVER", "vonage",
                        "VONAGE_API_KEY", "key",
                        "VONAGE_API_SECRET", "secret")))
            .build()) {
      HttpFake.on(app)
          .respond(
              "https://rest.nexmo.com/sms/json",
              FakeResponse.json(
                  Map.of("messages", List.of(Map.of("status", "9", "error-text", "Quota exceeded")))));
      Notifiable user = Notify.route("sms", "+15559998888");
      app.run(
          () ->
              assertThatThrownBy(() -> Notify.send(user, new OrderShippedSmsNotification("ORD-42")))
                  .hasStackTraceContaining("Quota exceeded"));
    }
  }
}
