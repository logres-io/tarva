package dev.tarva.passport;

import dev.tarva.auth.Auth;
import dev.tarva.http.Handler;
import dev.tarva.http.HttpException;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.identity.Principal;
import java.util.List;

/// Route middleware enforcing that the authenticated [Principal] possesses required scopes
/// (returning `401` if unauthenticated, `403` if required scopes are not satisfied).
public final class RequireScopes implements Middleware {

  private final List<String> required;
  private final boolean requireAll;

  private RequireScopes(List<String> required, boolean requireAll) {
    this.required = List.copyOf(required);
    this.requireAll = requireAll;
  }

  public static RequireScopes all(String... scopes) {
    return new RequireScopes(List.of(scopes), true);
  }

  public static RequireScopes any(String... scopes) {
    return new RequireScopes(List.of(scopes), false);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Principal principal = Auth.user(Principal.class);
    if (principal == null) {
      throw HttpException.unauthorized();
    }
    if (requireAll) {
      for (String scope : required) {
        if (!principal.hasScope(scope)) {
          throw new HttpException(403, "missing required scope: " + scope);
        }
      }
    } else if (!required.isEmpty()) {
      boolean matched = false;
      for (String scope : required) {
        if (principal.hasScope(scope)) {
          matched = true;
          break;
        }
      }
      if (!matched) {
        throw new HttpException(403, "missing any required scope: " + String.join(", ", required));
      }
    }
    return next.handle(request);
  }
}
