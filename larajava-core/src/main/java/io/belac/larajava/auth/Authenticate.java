package io.belac.larajava.auth;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.Redirect;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.Session;

/// Protects routes so only authenticated users may enter.
///
/// Guests requesting JSON (or apps without a route named `login`) receive `401 Unauthorized`.
/// Guests visiting an HTML route are redirected to the `login` route; for `GET` requests, the
/// requested URL is saved in the session so [Auth#redirectIntended(String)] sends them back after
/// logging in.
public final class Authenticate implements Middleware {

  public static final Authenticate INSTANCE = new Authenticate();

  public Authenticate() {}

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    if (Auth.check()) {
      return next.handle(request);
    }
    if (request.wantsJson() || !Current.urls().has("login")) {
      throw HttpException.unauthorized();
    }
    if (request.method() == Method.GET && Session.isBound()) {
      String url = request.rawQuery() == null
          ? request.path()
          : request.path() + "?" + request.rawQuery();
      Session.current().put(Auth.SESSION_INTENDED_URL, url);
    }
    return Redirect.route("login");
  }
}
