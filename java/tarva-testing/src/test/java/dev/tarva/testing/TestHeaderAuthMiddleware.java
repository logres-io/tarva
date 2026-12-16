package dev.tarva.testing;

import dev.tarva.http.Handler;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

/// Simple test middleware requiring a secret header, used to verify `TestClient.withoutMiddleware`.
final class TestHeaderAuthMiddleware implements Middleware {

  private final String headerName;
  private final String expectedValue;

  TestHeaderAuthMiddleware(String headerName, String expectedValue) {
    this.headerName = headerName;
    this.expectedValue = expectedValue;
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    if (!expectedValue.equals(request.header(headerName))) {
      return Response.status(401).withHeader("X-Auth-Blocked", "true");
    }
    return next.handle(request).withHeader("X-Auth-Passed", "true");
  }
}
