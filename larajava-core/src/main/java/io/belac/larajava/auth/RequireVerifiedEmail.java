package io.belac.larajava.auth;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.Redirect;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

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
