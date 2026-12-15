package dev.tarva.auth;

import dev.tarva.foundation.Current;
import dev.tarva.foundation.Redirect;
import dev.tarva.http.Handler;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;

/// Guest-only middleware (for login, signup and password-reset routes). Redirects logged-in users
/// to the `dashboard` route, or else `home`, or else `/`.
public final class RedirectIfAuthenticated implements Middleware {

  public static final RedirectIfAuthenticated INSTANCE = new RedirectIfAuthenticated();

  public RedirectIfAuthenticated() {}

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    if (!Auth.check()) {
      return next.handle(request);
    }
    if (Current.urls().has("dashboard")) {
      return Redirect.route("dashboard");
    }
    if (Current.urls().has("home")) {
      return Redirect.route("home");
    }
    return Redirect.to("/");
  }
}
