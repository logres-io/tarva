package dev.seroni.auth;

import dev.seroni.http.Handler;
import dev.seroni.http.HttpException;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import java.util.function.Predicate;

/// Route middleware ensuring that authenticated users enrolled in Two-Factor Authentication have
/// completed their TOTP / recovery-code challenge in the active session.
///
/// HTML browsers are redirected to the configured challenge path (default `/two-factor-challenge`);
/// JSON / API clients receive `403 Forbidden`.
public final class RequireTwoFactor implements Middleware {

  private final Predicate<Authenticatable> enrolled;
  private final String challengePath;

  private RequireTwoFactor(Predicate<Authenticatable> enrolled, String challengePath) {
    this.enrolled = enrolled;
    this.challengePath = challengePath;
  }

  /// Requires 2FA challenge completion for any authenticated user matching `enrolled`, redirecting
  /// HTML requests to `/two-factor-challenge`.
  public static RequireTwoFactor whenEnrolled(Predicate<Authenticatable> enrolled) {
    return new RequireTwoFactor(enrolled, "/two-factor-challenge");
  }

  public RequireTwoFactor challengePath(String path) {
    return new RequireTwoFactor(enrolled, path);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Authenticatable user = Auth.user(Authenticatable.class);
    if (user == null) {
      throw HttpException.unauthorized();
    }
    if (!enrolled.test(user)) {
      return next.handle(request);
    }
    if (request.hasSession() && TwoFactor.isVerified(request.session())) {
      return next.handle(request);
    }
    if (request.wantsJson()) {
      throw new HttpException(403, "Two-factor authentication challenge required.");
    }
    return Response.redirect(challengePath);
  }
}
