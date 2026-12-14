package dev.seroni.validation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.crypt.Encrypter;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.session.Session;
import dev.seroni.session.SessionManager;
import dev.seroni.session.StartSession;
import dev.seroni.testing.TestClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class ExtraValidationRulesTest {

  @Test
  void extraFormatDigitDateAndKeyRulesValidateCorrectly() {
    ValidationErrors validErrors = new ValidationErrors();
    InputData good =
        InputData.of(
            Map.of(
                "tz", "Europe/London",
                "payload", "{\"ok\":true}",
                "b64", "SGVsbG8=",
                "id", "01ARZ3NDEKTSV4RRFFQ69G5FAV",
                "mac", "AA:BB:CC:DD:EE:FF",
                "when", "2026-12-13",
                "link", "https://seroni.dev",
                "pin", "1234",
                "meta", Map.of("a", 1, "b", 2)));
    new Validator(good, null, validErrors)
        .run(
            Rules.of(
                Rule.field("tz", Rule.timezone()),
                Rule.field("payload", Rule.json()),
                Rule.field("b64", Rule.base64()),
                Rule.field("id", Rule.ulid()),
                Rule.field("mac", Rule.macAddress()),
                Rule.field("when", Rule.dateFormat("yyyy-MM-dd")),
                Rule.field("link", Rule.urlSchemes("https")),
                Rule.field("pin", Rule.minDigits(4), Rule.maxDigits(6), Rule.digitsBetween(4, 6)),
                Rule.field("meta", Rule.requiredKeys("a"), Rule.allowedKeys("a", "b"))));
    assertThat(validErrors.isEmpty()).isTrue();

    ValidationErrors badErrors = new ValidationErrors();
    InputData bad =
        InputData.of(
            Map.of(
                "tz", "Mars/Olympus",
                "payload", "{bad",
                "b64", "not-base64!",
                "id", "not-a-ulid",
                "mac", "ZZ:ZZ:ZZ:ZZ:ZZ:ZZ",
                "when", "13/12/2026",
                "link", "ftp://example.com",
                "pin", "12",
                "meta", Map.of("c", 3)));
    new Validator(
            bad,
            null,
            badErrors,
            Map.of("tz.timezone", "Custom TZ error for :attribute."),
            Map.of("tz", "time zone"))
        .run(
            Rules.of(
                Rule.field("tz", Rule.timezone()),
                Rule.field("payload", Rule.json()),
                Rule.field("b64", Rule.base64()),
                Rule.field("id", Rule.ulid()),
                Rule.field("mac", Rule.macAddress()),
                Rule.field("when", Rule.dateFormat("yyyy-MM-dd")),
                Rule.field("link", Rule.urlSchemes("https")),
                Rule.field("pin", Rule.minDigits(4)),
                Rule.field("meta", Rule.requiredKeys("a"))));
    assertThat(badErrors.asMap().get("tz")).containsExactly("Custom TZ error for time zone.");
    assertThat(badErrors.asMap().keySet())
        .containsExactlyInAnyOrder(
            "tz", "payload", "b64", "id", "mac", "when", "link", "pin", "meta");
  }

  @Test
  void namedErrorBagsFlashAndReadFromSession() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_KEY", "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")))
            .withServices(Encrypter.KEY, Encrypter::boot)
            .withServices(SessionManager.KEY, SessionManager::boot)
            .withMiddleware(m -> m.append(StartSession.INSTANCE))
            .withRouting(
                r -> {
                  r.post(
                      "/submit",
                      req -> {
                        throw ValidationException.withMessages("title", "Title required.")
                            .withErrorBag("createPost");
                      });
                  r.get(
                      "/check",
                      req ->
                          Response.json(
                              Map.of(
                                  "default", Session.current().errors().asMap(),
                                  "createPost", Session.current().errors("createPost").asMap())));
                })
            .build()) {
      TestClient client = TestClient.of(app);
      client.from("/check").post("/submit", "").assertStatus(302);
      var res = client.get("/check");
      res.assertOk();
      assertThat(res.text())
          .contains("\"default\":{}")
          .contains("\"createPost\":{\"title\":[\"Title required.\"]}");
    }
  }
}
