package scaffold

import "fmt"

func datastarWebRoutesJava(pkg, appTitle string) string {
	return fmt.Sprintf(`package %s.routes;

import %s.handlers.Home;
import dev.seroni.routing.Router;
import dev.seroni.ui.UiAssets;
import dev.seroni.ui.UiViews;

/// Web routes powered by Datastar 1.0.5 and the Seroni UI component kit (zero Node build).
public final class Web {

  private static final UiViews VIEWS =
      UiViews.builder(UiAssets.bundled())
          .titleSuffix(" - %s")
          .plainHttpCookies()
          .build();

  private Web() {}

  public static void register(Router router) {
    VIEWS.routes(router);
    router.middleware("web").group(web -> {
      web.get("/", req -> Home.index(req, VIEWS)).name("home");
      web.post("/ping", req -> Home.ping(req, VIEWS)).name("home.ping");
    });
  }
}
`, pkg, pkg, appTitle)
}

func datastarHomeHandlerJava(pkg, appTitle string) string {
	return fmt.Sprintf(`package %s.handlers;

import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.ui.UiViews;
import dev.seroni.ui.kit.Kit;
import dev.seroni.ui.kit.Markup;
import dev.seroni.ui.kit.Props;
import java.util.Map;

public final class Home {

  private Home() {}

  public static Response index(Request request, UiViews views) {
    var content = Kit.card(
        new Props.Card(null, null, null, null),
        out -> {
          Kit.badge(new Props.Badge("success", null, null, null), Markup.text("Datastar 1.0.5")).writeTo(out);
          out.writeContent("<h1 class=\"text-2xl font-semibold mt-3\">Welcome to %s</h1>");
          out.writeContent("<p class=\"mt-2 text-sm text-muted-foreground\">Server-rendered Java 27 + JTE UI kit with zero Node build step.</p>");
          out.writeContent("<div id=\"ping-status\" class=\"mt-4\"></div>");
          Kit.button(
                  new Props.Button(
                      "primary", "md", "button", null, false, null, "mt-4",
                      Map.of("data-on:click", "@post('/ping')")),
                  Markup.text("Live Datastar Patch"))
              .writeTo(out);
        },
        null);
    return views.page(request, "Welcome", content);
  }

  public static Response ping(Request request, UiViews views) {
    return views.stream(request, patches -> {
      patches.inner(
          "#ping-status",
          Kit.badge(new Props.Badge("info", null, null, null), Markup.text("Patched live over SSE!")));
    });
  }
}
`, pkg, appTitle)
}

func datastarAppTestJava(pkg, appTitle string) string {
	return fmt.Sprintf(`package %s;

import %s.bootstrap.App;
import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.testing.TestClient;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class AppTest {

  @Test
  void rendersDatastarPageAndServesUiAssets(@TempDir Path dir) {
    try (Application app = App.create(Env.of(Map.of(
        "APP_ENV", "testing",
        "APP_KEY", "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DATABASE_URL", "sqlite:" + dir.resolve("test.db"))))) {
      TestClient client = TestClient.of(app);

      client.get("/")
          .assertOk()
          .assertSee("Welcome to %s")
          .assertSee("kit.css?v=")
          .assertSee("datastar.js?v=");

      client.withHeader("Datastar-Request", "true")
          .get("/")
          .assertOk()
          .assertSee("event: datastar-patch-elements")
          .assertSee("id=\"seroni-page\"");

      client.get("/seroni-ui/kit.css").assertOk();
      client.get("/seroni-ui/datastar.js").assertOk();
    }
  }
}
`, pkg, pkg, appTitle)
}
