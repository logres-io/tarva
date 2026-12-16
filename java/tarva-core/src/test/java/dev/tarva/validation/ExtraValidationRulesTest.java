package dev.tarva.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.session.Session;
import dev.tarva.session.SessionManager;
import dev.tarva.session.StartSession;
import dev.tarva.testing.TestClient;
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
                "link", "https://tarva.dev",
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

  @Test
  void conditionalRulesValidateRequiredProhibitedAcceptedDeclinedAndExclude() {
    // 1. Boolean overloads via Rules.* and Rule.*
    ValidationErrors passBool = new ValidationErrors();
    InputData passData =
        InputData.of(
            Map.of(
                "company", "Tarva Inc",
                "terms", "yes",
                "opt_out", "false",
                "excluded_bad", "x"));
    new Validator(passData, null, passBool)
        .run(
            Rules.of(
                Rule.field("company", Rules.requiredIf(true), Rules.prohibitedIf(false)),
                Rule.field("optional_missing", Rules.requiredIf(false), Rules.requiredUnless(true)),
                Rule.field("banned", Rules.prohibitedIf(true), Rules.prohibitedUnless(false)),
                Rule.field("terms", Rules.acceptedIf(true)),
                Rule.field("skipped_terms", Rules.acceptedIf(false)),
                Rule.field("opt_out", Rules.declinedIf(true)),
                Rule.field("skipped_decline", Rules.declinedIf(false)),
                Rule.field("excluded_bad", Rule.required(), Rule.min(10), Rules.excludeIf(true)),
                Rule.field("excluded_missing", Rule.required(), Rules.excludeUnless(false))));
    assertThat(passBool.isEmpty()).isTrue();

    // 2. Boolean failure cases
    ValidationErrors failBool = new ValidationErrors();
    InputData failData =
        InputData.of(
            Map.of(
                "banned_if", "present",
                "banned_unless", "present",
                "terms", "no",
                "opt_out", "yes",
                "not_excluded", "ab"));
    new Validator(failData, null, failBool)
        .run(
            Rules.of(
                Rule.field("missing_if", Rules.requiredIf(true)),
                Rule.field("missing_unless", Rules.requiredUnless(false)),
                Rule.field("banned_if", Rules.prohibitedIf(true)),
                Rule.field("banned_unless", Rules.prohibitedUnless(false)),
                Rule.field("terms", Rules.acceptedIf(true)),
                Rule.field("opt_out", Rules.declinedIf(true)),
                Rule.field("not_excluded", Rules.excludeIf(false), Rule.min(5)),
                Rule.field("not_excluded_unless", Rules.excludeUnless(true), Rule.required())));
    assertThat(failBool.asMap().keySet())
        .containsExactlyInAnyOrder(
            "missing_if",
            "missing_unless",
            "banned_if",
            "banned_unless",
            "terms",
            "opt_out",
            "not_excluded",
            "not_excluded_unless");

    // 3. Supplier, Predicate<RuleContext>, and (otherField, values...) overloads
    ValidationErrors crossPass = new ValidationErrors();
    InputData crossData =
        InputData.of(
            Map.of(
                "account_type", "business",
                "country", "US",
                "vat_number", "US-12345",
                "marketing_opt_out", "0",
                "tos", "1",
                "coupon", "BAD"));
    new Validator(crossData, null, crossPass)
        .run(
            Rules.of(
                Rule.field(
                    "vat_number",
                    Rule.requiredIf("account_type", "business", "enterprise"),
                    Rule.prohibitedUnless("account_type", "business")),
                Rule.field(
                    "personal_id",
                    Rule.prohibitedIf("account_type", "business"),
                    Rule.requiredUnless("account_type", "business")),
                Rule.field("tos", Rule.acceptedIf("account_type", "business")),
                Rule.field("marketing_opt_out", Rule.declinedIf(() -> true)),
                Rule.field(
                    "coupon",
                    Rule.min(20),
                    Rule.excludeIf(ctx -> "US".equals(ctx.lookup("country").text()))),
                Rule.field(
                    "eu_only",
                    Rule.required(),
                    Rule.excludeUnless("country", "DE", "FR"))));
    assertThat(crossPass.isEmpty()).isTrue();

    ValidationErrors crossFail = new ValidationErrors();
    InputData crossBad =
        InputData.of(
            Map.of(
                "account_type", "business",
                "personal_id", "should-not-be-here",
                "tos", "false",
                "marketing_opt_out", "true"));
    new Validator(crossBad, null, crossFail)
        .run(
            Rules.of(
                Rule.field("vat_number", Rule.requiredIf("account_type", "business")),
                Rule.field("personal_id", Rule.prohibitedIf("account_type", "business")),
                Rule.field("tos", Rule.acceptedIf("account_type", "business")),
                Rule.field("marketing_opt_out", Rule.declinedIf("account_type", "business"))));
    assertThat(crossFail.asMap().get("vat_number"))
        .containsExactly("The vat number field is required when account type is business.");
    assertThat(crossFail.asMap().get("personal_id"))
        .containsExactly("The personal id field is prohibited when account type is business.");
    assertThat(crossFail.asMap().get("tos"))
        .containsExactly("The tos field must be accepted when account type is business.");
    assertThat(crossFail.asMap().get("marketing_opt_out"))
        .containsExactly("The marketing opt out field must be declined when account type is business.");

    assertThatThrownBy(() -> Rule.requiredIf("other"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void extraRulesHandleBoundariesAndEdgeCases() {
    ValidationErrors pass = new ValidationErrors();
    InputData boundaryGood =
        InputData.of(
            Map.of(
                "tz", "UTC",
                "json_arr", "[1, 2, 3]",
                "b64_empty", "",
                "ulid_lower", "01arz3ndektsv4rrffq69g5fav",
                "mac_dash", "aa-bb-cc-dd-ee-ff",
                "date_ts", "2026-12-16 14:30",
                "url_http", "HTTP://example.com/path",
                "digits_neg", "-1234",
                "meta", Map.of("k1", "v1", "k2", "v2")));
    new Validator(boundaryGood, null, pass)
        .run(
            Rules.of(
                Rule.field("tz", Rule.timezone()),
                Rule.field("json_arr", Rule.json()),
                Rule.field("b64_empty", Rule.base64()),
                Rule.field("ulid_lower", Rule.ulid()),
                Rule.field("mac_dash", Rule.macAddress()),
                Rule.field("date_ts", Rule.dateFormat("yyyy-MM-dd HH:mm")),
                Rule.field("url_http", Rule.urlSchemes("http", "https")),
                Rule.field("digits_neg", Rule.minDigits(4), Rule.maxDigits(4)),
                Rule.field("meta", Rule.requiredKeys("k1", "k2"), Rule.allowedKeys("k1", "k2", "k3"))));
    assertThat(pass.isEmpty()).isTrue();

    ValidationErrors fail = new ValidationErrors();
    InputData boundaryBad =
        InputData.of(
            Map.of(
                "tz", "Not/AZone",
                "json_str", "not json",
                "b64_bad", "abc",
                "ulid_short", "01ARZ3NDEKTSV4RRFFQ69G5FA",
                "mac_mixed", "AA:BB-CC:DD:EE:FF",
                "date_bad", "2026-02-30",
                "url_no_host", "https://",
                "digits_many", "1234567",
                "digits_alpha", "12a4",
                "meta", Map.of("k1", "v1", "extra", "boom")));
    new Validator(boundaryBad, null, fail)
        .run(
            Rules.of(
                Rule.field("tz", Rule.timezone()),
                Rule.field("json_str", Rule.json()),
                Rule.field("b64_bad", Rule.base64()),
                Rule.field("ulid_short", Rule.ulid()),
                Rule.field("mac_mixed", Rule.macAddress()),
                Rule.field("date_bad", Rule.dateFormat("yyyy-MM-dd")),
                Rule.field("url_no_host", Rule.urlSchemes("https")),
                Rule.field("digits_many", Rule.maxDigits(6)),
                Rule.field("digits_alpha", Rule.minDigits(4)),
                Rule.field("meta", Rule.allowedKeys("k1", "k2"))));
    assertThat(fail.asMap().keySet())
        .containsExactlyInAnyOrder(
            "tz",
            "json_str",
            "b64_bad",
            "ulid_short",
            "mac_mixed",
            "date_bad",
            "url_no_host",
            "digits_many",
            "digits_alpha",
            "meta");
  }
}
