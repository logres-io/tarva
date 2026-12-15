package dev.tarva.passport;

import dev.tarva.auth.Auth;
import dev.tarva.http.Handler;
import dev.tarva.http.HttpException;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.identity.Principal;
import java.util.List;

/// Route middleware enforcing that the authenticated [Principal] possesses every required scope
/// (returning `401` if unauthenticated, `403` if any required scope is missing).
public final class RequireScopes implements Middleware {

  private final List<String> required;

  private RequireScopes(List<String> required) {
    this.required = List.copyOf(required);
  }

  public static RequireScopes all(String... scopes) {
    return new RequireScopes(List.of(scopes));
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Principal principal = Auth.user(Principal.class);
    if (principal == null) {
      throw HttpException.unauthorized();
    }
    for (String scope : required) {
      if (!principal.hasScope(scope)) {
        throw new HttpException(403, "missing required scope: " + scope);
      }
    }
    return next.handle(request);
  }
}
