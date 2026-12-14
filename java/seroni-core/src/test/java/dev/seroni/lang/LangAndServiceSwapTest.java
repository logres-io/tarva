package dev.seroni.lang;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.foundation.ServiceSwap;
import dev.seroni.http.Response;
import dev.seroni.testing.TestClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class LangAndServiceSwapTest {

  private static final ServiceKey<String> GREETING = ServiceKey.create("greeting");

  @Test
  void translatorLoadsJsonSubstitutesPlaceholdersPluralizesAndFallsBack(@TempDir Path dir)
      throws Exception {
    Files.writeString(dir.resolve("en.json"), "{\"welcome\":\"Hello, :Name!\",\"apples\":\"{0} none|{1} one apple|[2,*] :count apples\"}");
    Path frDir = dir.resolve("fr");
    Files.createDirectories(frDir);
    Files.writeString(frDir.resolve("messages.json"), "{\"hello\":\"Bonjour :name\"}");

    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "APP_LOCALE", "en",
                        "APP_FALLBACK_LOCALE", "en",
                        "APP_LANG_PATH", dir.toString())))
            .withMiddleware(m -> m.append(new SetLocale(List.of("en", "fr"))))
            .withRouting(
                r ->
                    r.get(
                        "/hello",
                        req ->
                            Response.text(
                                Lang.locale()
                                    + ":"
                                    + Lang.get("messages.hello", Map.of("name", "ada")))))
            .build()) {
      app.run(
          () -> {
            assertThat(Lang.get("welcome", Map.of("name", "ada"))).isEqualTo("Hello, Ada!");
            assertThat(Lang.choice("apples", 0)).isEqualTo("none");
            assertThat(Lang.choice("apples", 1)).isEqualTo("one apple");
            assertThat(Lang.choice("apples", 5)).isEqualTo("5 apples");
            assertThat(Lang.get("messages.hello", Map.of("name", "ada"), "fr"))
                .isEqualTo("Bonjour ada");
            // Missing French key falls back to English
            assertThat(Lang.get("welcome", Map.of("name", "ada"), "fr")).isEqualTo("Hello, Ada!");
          });

      var frRes =
          TestClient.of(app).withHeader("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8").get("/hello");
      frRes.assertOk();
      assertThat(frRes.text()).isEqualTo("fr:Bonjour ada");
    }
  }

  @Test
  void applicationSwapTemporarilyReplacesServiceAndRestoresOnClose() {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withServices(GREETING, ctx -> "original")
            .withRouting(r -> r.get("/g", req -> Response.text(GREETING.get())))
            .build()) {
      assertThat(TestClient.of(app).get("/g").text()).isEqualTo("original");

      try (ServiceSwap ignored = app.swap(GREETING, "faked")) {
        assertThat(TestClient.of(app).get("/g").text()).isEqualTo("faked");
      }

      assertThat(TestClient.of(app).get("/g").text()).isEqualTo("original");
    }
  }
}
