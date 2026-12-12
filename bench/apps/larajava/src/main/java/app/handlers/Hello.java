package app.handlers;

import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.util.Map;

/// The routes that touch no database.
public final class Hello {

  private Hello() {}

  /// `GET /api/text`
  public static Response text(Request request) {
    return Response.text("Hello World");
  }

  /// `GET /api/json`
  public static Response json(Request request) {
    return Response.json(Map.of("message", "Hello World"));
  }

  /// `GET /api/echo/{name}/{number}`
  public static Response echo(Request request) {
    return Response.text("name=" + request.param("name") + " number=" + request.param("number"));
  }
}
