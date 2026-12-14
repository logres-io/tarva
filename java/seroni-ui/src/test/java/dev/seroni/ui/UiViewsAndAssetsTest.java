package dev.seroni.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.testing.TestClient;
import dev.seroni.ui.i18n.LocaleResolver;
import dev.seroni.ui.kit.Kit;
import dev.seroni.ui.kit.Markup;
import dev.seroni.ui.kit.Props;
import dev.seroni.ui.theme.ThemeValues;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class UiViewsAndAssetsTest {

  @Test
  void bundledAssetsMatchPinnedSha256ServeIconsAndAnswer304() throws Exception {
    UiAssets assets =
        UiAssets.bundled()
            .withFile(
                "app-theme.css",
                ":root { --primary: #1d4ed8; }\n".getBytes(StandardCharsets.UTF_8));

    assertThat(assets.names())
        .contains(
            "kit.css",
            "datastar.js",
            "lucide-sprite.svg",
            "fc-code-editor.js",
            "fc-diagram.js",
            "mermaid.min.js",
            "KIT-THIRD-PARTY-NOTICES.md",
            "app-theme.css");
    assertThat(assets.hasIcon("x")).isTrue();
    assertThat(assets.hasIcon("search")).isTrue();
    assertThat(assets.hasIcon("definitely-not-a-real-icon")).isFalse();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withRouting(assets::routes)
            .build()) {
      TestClient client = TestClient.of(app);

      assertSha(client, "datastar.js", UiAssets.DATASTAR_SHA256);
      assertSha(client, "mermaid.min.js", UiAssets.MERMAID_SHA256);
      assertSha(client, "fc-code-editor.js", UiAssets.CODE_EDITOR_SHA256);
      assertSha(client, "fc-diagram.js", UiAssets.DIAGRAM_SHA256);

      String cssUrl = assets.url("kit.css");
      var css = client.get(cssUrl);
      css.assertOk();
      assertThat(css.header("Cache-Control")).contains("immutable");
      assertThat(css.header("X-Content-Type-Options")).isEqualTo("nosniff");
      client.withHeader("If-None-Match", css.header("ETag")).get(cssUrl).assertStatus(304);

      client.get(assets.url("app-theme.css")).assertOk().assertSee("--primary: #1d4ed8");
      client.get("/seroni-ui/unknown.js").assertStatus(404);
    }
  }

  @Test
  void uiViewsRendersFullDocumentOnNavigationAndDatastarPatchOnDatastarRequest() {
    UiAssets assets =
        UiAssets.bundled()
            .withFile(
                "app-theme.css",
                ":root {\n  --primary: #1d4ed8;\n}\n.dark {\n  --primary: #60a5fa;\n}\n"
                    .getBytes(StandardCharsets.UTF_8));

    ClientTheme acmeTheme =
        new ClientTheme(
            new ThemeValues(Map.of("--primary", "#047857"), Map.of("--primary", "#34d399")),
            new Props.Brand("Acme Corp", "/logo.svg", null, 28));

    UiViews views =
        UiViews.builder(assets)
            .titleSuffix(" - Seroni")
            .theme("app-theme.css")
            .plainHttpCookies()
            .locales(LocaleResolver.builder().supported("en", "af").build())
            .flash("saved", new Props.FlashMessage("success", "Order saved", null, false, null))
            .clientTheme(
                req ->
                    "acme".equals(req.header("X-Tenant"))
                        ? acmeTheme
                        : ClientTheme.NONE)
            .shell(
                req ->
                    new Props.AppShell(
                        "/",
                        List.of(new Props.NavGroup("Main", List.of(new Props.NavItem("Home", "/", null, true)))),
                        null,
                        0,
                        new Props.ShellUser("Ada Lovelace", "ada@seroni.dev", null),
                        "1.0.0",
                        "/profile",
                        null,
                        "/logout",
                        null,
                        null,
                        null))
            .build();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withRouting(
                r -> {
                  views.routes(r);
                  r.get(
                      "/orders",
                      req ->
                          views.page(
                              req,
                              "Orders",
                              Kit.badge(
                                  new Props.Badge("success", null, null, null),
                                  Markup.text("Active"))));
                  r.post("/orders", req -> views.seeOther(req, "/orders", "saved"));
                  r.post(
                      "/orders/live",
                      req ->
                          views.stream(
                              req,
                              patches -> {
                                patches.flash("info", "Updated live", "Row 42");
                                patches.signals(Map.of("saving", false));
                                patches.replaceURL("/orders?tab=active");
                              }));
                })
            .build()) {
      TestClient client = TestClient.of(app);

      // Normal navigation renders full HTML document with shell, CSP, security headers, and theme
      var page = client.withHeader("Accept-Language", "af").get("/orders");
      page.assertOk();
      assertThat(page.header("Content-Security-Policy")).contains("script-src 'self' 'unsafe-eval'");
      assertThat(page.header("X-Content-Type-Options")).isEqualTo("nosniff");
      assertThat(page.text())
          .contains("<!DOCTYPE html>")
          .contains("<html lang=\"af\"")
          .contains("<title>Orders - Seroni</title>")
          .contains("id=\"seroni-page\"")
          .contains("kit.css?v=")
          .contains("app-theme.css?v=")
          .contains("datastar.js?v=")
          .contains("Active");

      // Datastar request gets SSE element morph of #seroni-page
      var ds = client.withHeader("Datastar-Request", "true").get("/orders");
      ds.assertOk();
      assertThat(ds.header("Content-Type")).contains("text/event-stream");
      assertThat(ds.text())
          .contains("event: datastar-patch-elements")
          .contains("id=\"seroni-page\"")
          .contains("Active")
          .doesNotContain("<!DOCTYPE html>");

      // Flash cookie across 303 redirect renders once and clears
      var created = client.post("/orders", "");
      created.assertStatus(303);
      var afterRedirect = client.get("/orders");
      afterRedirect.assertOk().assertSee("Order saved");
      var secondVisit = client.get("/orders");
      secondVisit.assertOk();
      assertThat(secondVisit.text()).doesNotContain("Order saved");

      // Datastar stream patches flash, signals, and replaceURL
      var live = client.withHeader("Datastar-Request", "true").post("/orders/live", "");
      live.assertOk();
      assertThat(live.text())
          .contains("event: datastar-patch-elements")
          .contains("Updated live")
          .contains("event: datastar-patch-signals")
          .contains("\"saving\":false")
          .contains("history.replaceState");

      // Per-tenant client theme CSS route + brand override
      var acmePage = client.withHeader("X-Tenant", "acme").get("/orders");
      acmePage.assertOk().assertSee("/seroni-ui/client/theme.css?v=").assertSee("Acme Corp");

      var acmeCss = client.withHeader("X-Tenant", "acme").get("/seroni-ui/client/theme.css");
      acmeCss.assertOk().assertSee("--primary:#047857").assertSee("--primary:#34d399");
      client
          .withHeader("X-Tenant", "acme")
          .withHeader("If-None-Match", acmeCss.header("ETag"))
          .get("/seroni-ui/client/theme.css")
          .assertStatus(304);

      client.get("/seroni-ui/client/theme.css").assertStatus(404);
    }
  }

  @Test
  void viewCspValidatesScriptHashesAndImageSources() {
    String base = ViewCsp.policy();
    assertThat(base)
        .contains("script-src 'self' 'unsafe-eval'")
        .contains("img-src 'self' data:")
        .contains("frame-ancestors 'none'");

    String extended =
        ViewCsp.policy(
            List.of("sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="),
            List.of("https://TILE.OpenStreetMap.org", "https://*.cdn.example.com:8443"));
    assertThat(extended)
        .contains("'sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='")
        .contains("img-src 'self' data: https://tile.openstreetmap.org https://*.cdn.example.com:8443");

    assertThatThrownBy(() -> ViewCsp.policy("not-a-hash")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ViewCsp.policy(List.of(), List.of("http://insecure.example.com")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static void assertSha(TestClient client, String asset, String expectedSha) throws Exception {
    var resp = client.get("/seroni-ui/" + asset);
    resp.assertOk();
    String actual =
        HexFormat.of()
            .formatHex(MessageDigest.getInstance("SHA-256").digest(resp.response().bodyBytes()));
    assertThat(actual).as("SHA-256 of %s", asset).isEqualTo(expectedSha);
  }
}
