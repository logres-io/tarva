package dev.tarva.lang;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.testing.TestClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class LangEdgeCasesTest {

  @Test
  void substitutesUppercaseCapitalizedLowercasePlaceholdersAndNestedCatalogKeys(@TempDir Path dir)
      throws Exception {
    Files.writeString(
        dir.resolve("en.json"),
        """
        {
          "greet": "hi :name, hello :Name, SHOUT :NAME!",
          "empty_test": "val=:val|Cap=:Val|UP=:VAL",
          "auth": {
            "errors": {
              "throttle": "Too many attempts. Retry in :seconds seconds."
            }
          }
        }
        """);

    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_LOCALE", "en",
                        "APP_FALLBACK_LOCALE", "en",
                        "APP_LANG_PATH", dir.toString())))
            .build()) {
      app.run(() -> {
        assertThat(Lang.get("greet", Map.of("name", "ada")))
            .isEqualTo("hi ada, hello Ada, SHOUT ADA!");
        assertThat(Lang.get("empty_test", Map.of("val", "")))
            .isEqualTo("val=|Cap=|UP=");

        // Nested catalog keys
        assertThat(Lang.has("auth.errors.throttle")).isTrue();
        assertThat(Lang.has("auth.errors.nonexistent")).isFalse();
        assertThat(Lang.get("auth.errors.throttle", Map.of("seconds", 30)))
            .isEqualTo("Too many attempts. Retry in 30 seconds.");

        // Missing key falls back to key string with placeholder substitution
        assertThat(Lang.get("Welcome :Name", Map.of("name", "grace")))
            .isEqualTo("Welcome Grace");
      });
    }
  }

  @Test
  void choiceHandlesNegativeAndBoundedRangesAndTwoPartFallback() {
    Translator translator = new Translator("en", "en");
    translator.addLines(
        "en",
        Map.of(
            "temp",
            "[*,-2] freezing (:count)|{-1} minus one|{0} zero|{1} one|[2,5] a few (:count)|[6,*] many (:count)",
            "simple",
            "one item|:count items"));

    assertThat(translator.choice("temp", -10, Map.of(), null)).isEqualTo("freezing (-10)");
    assertThat(translator.choice("temp", -2, Map.of(), null)).isEqualTo("freezing (-2)");
    assertThat(translator.choice("temp", -1, Map.of(), null)).isEqualTo("minus one");
    assertThat(translator.choice("temp", 0, Map.of(), null)).isEqualTo("zero");
    assertThat(translator.choice("temp", 1, Map.of(), null)).isEqualTo("one");
    assertThat(translator.choice("temp", 2, Map.of(), null)).isEqualTo("a few (2)");
    assertThat(translator.choice("temp", 4, Map.of(), null)).isEqualTo("a few (4)");
    assertThat(translator.choice("temp", 5, Map.of(), null)).isEqualTo("a few (5)");
    assertThat(translator.choice("temp", 6, Map.of(), null)).isEqualTo("many (6)");

    // Standard 2-part singular|plural
    assertThat(translator.choice("simple", 1, Map.of(), null)).isEqualTo("one item");
    assertThat(translator.choice("simple", 0, Map.of(), null)).isEqualTo("0 items");
    assertThat(translator.choice("simple", -1, Map.of(), null)).isEqualTo("-1 items");
    assertThat(translator.choice("simple", 3, Map.of(), null)).isEqualTo("3 items");
  }

  @Test
  void setLocaleFallsBackToDefaultOnUnsupportedAcceptLanguageAndHonorsQueryAndBaseSubtag() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_LOCALE", "en",
                        "APP_FALLBACK_LOCALE", "en")))
            .withMiddleware(m -> m.append(new SetLocale(List.of("en", "fr"))))
            .withRouting(r -> r.get("/loc", req -> Response.text(Lang.locale())))
            .build()) {
      TestClient client = TestClient.of(app);

      // Unsupported Accept-Language falls back to default APP_LOCALE ("en")
      client.withHeader("Accept-Language", "ja-JP,zh;q=0.9,de;q=0.8")
          .get("/loc")
          .assertOk()
          .assertSee("en");

      // Missing Accept-Language falls back to default ("en")
      client.get("/loc").assertOk().assertSee("en");

      // Regional subtag matches base language ("fr-CA" -> "fr")
      client.withHeader("Accept-Language", "de-DE,fr-CA;q=0.8")
          .get("/loc")
          .assertOk()
          .assertSee("fr");

      // Query param overrides Accept-Language when supported
      client.withHeader("Accept-Language", "en-US")
          .get("/loc?lang=fr")
          .assertOk()
          .assertSee("fr");

      // Unsupported query param falls through to Accept-Language
      client.withHeader("Accept-Language", "fr-FR")
          .get("/loc?lang=es")
          .assertOk()
          .assertSee("fr");
    }
  }
}
