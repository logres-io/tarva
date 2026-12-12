package io.belac.larajava.auth;

import io.belac.larajava.http.Handler;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

/// Stateless request-guard authentication middleware (for API bearer tokens, API keys, etc.).
///
/// Honors `TestClient.actingAs` without running the guard, and answers `401 Unauthorized` when the
/// guard returns `null`.
public final class AuthVia<U extends Authenticatable> implements Middleware {

  private final RequestGuard<U> guard;

  private AuthVia(RequestGuard<U> guard) {
    this.guard = guard;
  }

  public static <U extends Authenticatable> AuthVia<U> of(RequestGuard<U> guard) {
    return new AuthVia<>(guard);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Authenticatable user = AuthContext.ACTING_AS.isBound()
        ? AuthContext.ACTING_AS.get()
        : guard.authenticate(request);
    if (user == null) {
      throw HttpException.unauthorized();
    }
    AuthContext ctx = new AuthContext(user, null, "email", false);
    return ScopedValue.where(AuthContext.CURRENT, ctx).call(() -> next.handle(request));
  }
}
