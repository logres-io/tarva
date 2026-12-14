package dev.seroni.passport;

import dev.seroni.auth.Auth;
import dev.seroni.http.Handler;
import dev.seroni.http.HttpException;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.identity.Principal;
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
