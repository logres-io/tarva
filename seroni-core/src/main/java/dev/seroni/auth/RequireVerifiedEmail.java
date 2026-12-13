package dev.seroni.auth;

import dev.seroni.foundation.Current;
import dev.seroni.foundation.Redirect;
import dev.seroni.http.Handler;
import dev.seroni.http.HttpException;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;

/// Ensures the logged-in user has verified their email address ([MustVerifyEmail]).
///
/// Unverified users receive `403 Forbidden` for JSON requests (or when no `verification.notice`
/// route exists), or a redirect to `verification.notice` on HTML routes.
public final class RequireVerifiedEmail implements Middleware {

  public static final RequireVerifiedEmail INSTANCE = new RequireVerifiedEmail();

  public RequireVerifiedEmail() {}

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Authenticatable current = Auth.currentUser();
    if (current == null) {
      throw HttpException.unauthorized();
    }
    if (current instanceof MustVerifyEmail verifiable && !verifiable.hasVerifiedEmail()) {
      if (request.wantsJson() || !Current.urls().has("verification.notice")) {
        throw new HttpException(403, "Your email address is not verified.");
      }
      return Redirect.route("verification.notice");
    }
    return next.handle(request);
  }
}
