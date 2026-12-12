package io.belac.larajava.auth;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.Redirect;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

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
