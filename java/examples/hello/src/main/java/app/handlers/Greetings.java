package app.handlers;

import app.services.Services;
import dev.seroni.http.Request;
import dev.seroni.http.Response;

/// Greeting handlers.
public final class Greetings {

  private Greetings() {}

  /// `GET /hello/{name}`
  public static Response show(Request request) {
    String text = Services.from().greeter().greet(request.param("name"));
    return Response.html("<!doctype html><title>Hello</title><p>" + text + "</p>");
  }
}
