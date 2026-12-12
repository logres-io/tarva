package io.belac.larajava.views.jte;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.head.Head;
import io.belac.larajava.inertia.Inertia;
import io.belac.larajava.inertia.InertiaMiddleware;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import io.belac.larajava.view.ViewRegistry;
import io.belac.larajava.vite.Vite;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InertiaRootViewTest {

  /// The root view a new application starts with.
  private static final String APP_JTE = """
      @param io.belac.larajava.inertia.InertiaRoot page
      @param io.belac.larajava.views.jte.JteHelpers lv
      <!DOCTYPE html>
      <html lang="en" class="${String.valueOf(page.data().getOrDefault("theme", "light"))}">
          <head>
              <meta charset="utf-8">
              ${lv.viteReactRefresh()}
              ${lv.vite("resources/js/app.tsx", "resources/js/pages/" + page.component() + ".tsx")}
              ${lv.raw(page.head())}
          </head>
          <body class="antialiased">
              ${lv.raw(page.body())}
          </body>
      </html>
      """;

  private static final String MANIFEST = """
      {
        "resources/js/app.tsx": {"file": "assets/app-4f2a.js", "isEntry": true, "css": ["assets/app-77aa.css"]},
        "resources/js/pages/Welcome.tsx": {"file": "assets/Welcome-ab12.js", "isDynamicEntry": true,
                                           "imports": ["resources/js/app.tsx"]}
      }
      """;

  private static Application app(Path dir, boolean debug) throws Exception {
    Files.createDirectories(dir.resolve("views"));
    Files.createDirectories(dir.resolve("public/build/.vite"));
    Files.writeString(dir.resolve("views/app.jte"), APP_JTE);
    Files.writeString(dir.resolve("public/build/.vite/manifest.json"), MANIFEST);
    return Application.configure(Env.of(Map.of(
            "APP_ENV", "testing",
            "APP_NAME", "Acme",
            "APP_DEBUG", Boolean.toString(debug),
            "APP_PUBLIC_DIR", dir.resolve("public").toString())))
        .withServices(ViewRegistry.KEY, JteViews.builder()
            .root(dir.resolve("views"))
            .classDirectory(dir.resolve("jte-classes"))
            .boot())
        .withMiddleware(m -> m.alias("inertia", InertiaMiddleware.defaults()))
        .withRouting(r -> r.middleware("inertia").group(web -> {
          web.get("/", request -> {
            Head.setTitle("Welcome");
            Inertia.viewData("theme", "dark");
            Vite.withCspNonce("abc123");
            return Inertia.render("Welcome", "framework", "Larajava <27>");
          });
          web.inertia("/about", "About");
        }))
        .build();
  }

  @Test
  void theJteRootViewLoadsTheBuiltAssetsAndHoldsThePage(@TempDir Path dir) throws Exception {
    try (Application app = app(dir, false)) {
      TestClient http = TestClient.of(app);
      String version = Vite.of(dir.resolve("public")).manifestHash();

      TestResponse page = http.get("/").assertOk().assertViewIs("app");
      assertThat(page.text()).isEqualTo("""
          <!DOCTYPE html>
          <html lang="en" class="dark">
              <head>
                  <meta charset="utf-8">
                 \s
                  <link rel="stylesheet" href="/build/assets/app-77aa.css" nonce="abc123">
          <script type="module" src="/build/assets/app-4f2a.js" nonce="abc123"></script>
          <script type="module" src="/build/assets/Welcome-ab12.js" nonce="abc123"></script>
                  <title data-inertia="title">Welcome · Acme</title>
              </head>
              <body class="antialiased">
                  <script data-page="app" type="application/json">{"component":"Welcome","props":\
          {"errors":{},"framework":"Larajava \\u003c27\\u003e","head":["\\u003ctitle data-inertia=\\"title\\"\
          \\u003eWelcome · Acme\\u003c/title\\u003e"]},"url":"/","version":"%s","sharedProps":\
          ["errors","head"]}</script><div id="app"></div>
              </body>
          </html>
          """.formatted(version));
      page.assertInertia("Welcome").assertProp("framework", "Larajava <27>");

      // The asset version is the manifest's hash: the client's next visit carries it.
      page.reload().assertOk().assertJsonPath("version", version);
      http.asInertia("stale").get("/").assertStatus(409);

      // A page whose component was not built fails, naming the entry to add.
      assertThat(http.getJson("/about").assertStatus(500).json().path("message").asString())
          .isEqualTo("Server Error");
    }
  }

  @Test
  void withoutABuildThePageStillRendersWithACommentWhereTheAssetsWouldBe(@TempDir Path dir)
      throws Exception {
    try (Application app = app(dir, false)) {
      Files.delete(dir.resolve("public/build/.vite/manifest.json"));
      TestResponse page = TestClient.of(app).get("/about").assertOk();

      assertThat(page.text())
          .contains("<!-- Vite manifest not found -->")
          .doesNotContain("<script type=\"module\"");
      // With nothing built there is no version to compare.
      page.assertInertia("About").reload().assertOk().assertJsonPath("version", "");
    }
  }

  @Test
  void whileViteRunsTheRootViewLoadsFromItsDevelopmentServer(@TempDir Path dir) throws Exception {
    try (Application app = app(dir, true)) {
      Files.writeString(dir.resolve("public/hot"), "http://localhost:5173");
      String page = TestClient.of(app).get("/about").assertOk().text();

      assertThat(page)
          .contains("import RefreshRuntime from 'http://localhost:5173/@react-refresh'")
          .contains("<script type=\"module\" src=\"http://localhost:5173/@vite/client\"></script>\n"
              + "<script type=\"module\" src=\"http://localhost:5173/resources/js/app.tsx\"></script>\n"
              + "<script type=\"module\" src=\"http://localhost:5173/resources/js/pages/About.tsx\"></script>")
          .contains("<html lang=\"en\" class=\"light\">")
          .contains("\"component\":\"About\"");
    }
  }
}
