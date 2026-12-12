package app.middleware;

import app.services.Services;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/// Lets a request through only with `Authorization: Bearer <API_TOKEN>`. With no token set, the
/// API is closed.
public final class RequireToken implements Middleware {

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String expected = Services.from().apiToken();
    String header = request.header("Authorization");
    String given = header != null && header.startsWith("Bearer ") ? header.substring(7) : "";
    boolean ok = !expected.isEmpty()
        && MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    if (!ok) {
      throw HttpException.unauthorized();
    }
    return next.handle(request);
  }
}
