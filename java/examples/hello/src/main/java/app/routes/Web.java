package app.routes;

import app.handlers.Greetings;
import dev.seroni.foundation.Redirect;
import dev.seroni.head.Head;
import dev.seroni.http.Response;
import dev.seroni.inertia.Inertia;
import dev.seroni.routing.Router;
import java.util.Map;

/// Browser routes, like `routes/web.go`.
public final class Web {

  private Web() {}

  public static void routes(Router router) {
    router.get("/", request -> Response.html(
        "<!doctype html><title>Seroni</title><h1>Seroni</h1>"
            + "<p>Try <a href=\"/hello/Ada\">/hello/Ada</a>.</p>"))
        .name("home");

    router.get("/hello/{name}", Greetings::show).name("hello").whereAlpha("name");

    router.get("/hi/{name}", request -> Redirect.route("hello", "name", request.param("name")))
        .name("hi");

    router.get("/inertia", request -> {
      Head.setTitle("Hello Inertia");
      return Inertia.render("Hello",
          "greeting", "Hello from Seroni",
          "stats", Inertia.defer(() -> Map.of("java", Runtime.version().feature())));
    }).middleware("inertia").name("inertia");
  }
}
