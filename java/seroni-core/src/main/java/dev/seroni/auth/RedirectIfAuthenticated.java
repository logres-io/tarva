package dev.seroni.auth;

import dev.seroni.foundation.Current;
import dev.seroni.foundation.Redirect;
import dev.seroni.http.Handler;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;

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
