package app.routes;

import app.handlers.Greetings;
import io.belac.larajava.foundation.Redirect;
import io.belac.larajava.http.Response;
import io.belac.larajava.routing.Router;

/// Browser routes, like `routes/web.go`.
public final class Web {

  private Web() {}

  public static void routes(Router router) {
    router.get("/", request -> Response.html(
        "<!doctype html><title>Larajava</title><h1>Larajava</h1>"
            + "<p>Try <a href=\"/hello/Ada\">/hello/Ada</a>.</p>"))
        .name("home");

    router.get("/hello/{name}", Greetings::show).name("hello").whereAlpha("name");

    router.get("/hi/{name}", request -> Redirect.route("hello", "name", request.param("name")))
        .name("hi");
  }
}
