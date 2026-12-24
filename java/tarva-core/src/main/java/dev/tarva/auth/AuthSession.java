package dev.tarva.auth;

import dev.tarva.http.Cookie;
import dev.tarva.http.Handler;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.session.Session;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.jspecify.annotations.Nullable;

/// Session-based authentication middleware appended to the `web` group after `StartSession`.
///
/// Resolves the logged-in user once per request from the session (verifying the stored password
/// fingerprint) or from a valid `remember_web` cookie, binds [AuthContext], and applies any
/// remember-cookie changes made during the request.
public final class AuthSession<U extends Authenticatable> implements Middleware {

  private final UserProvider<U> provider;
  private final String usernameField;

  private AuthSession(UserProvider<U> provider, String usernameField) {
    this.provider = provider;
    this.usernameField = usernameField;
  }

  public static <U extends Authenticatable> AuthSession<U> of(UserProvider<U> provider) {
    return new AuthSession<>(provider, "email");
  }

  /// Sets the login credential field name used for validation errors (default `"email"`).
  public AuthSession<U> withUsernameField(String field) {
    return new AuthSession<>(provider, field);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Session session = Session.current();
    Authenticatable resolved = resolveUser(request, session);
    AuthContext ctx = new AuthContext(resolved, provider, usernameField, true);
    Response response = ScopedValue.where(AuthContext.CURRENT, ctx)
        .call(() -> next.handle(request));
    if (ctx.shouldClearRememberCookie()) {
      response = response.withoutCookie(Auth.REMEMBER_COOKIE);
    } else if (ctx.pendingRememberCookie() != null) {
      response = response.withCookie(
          Cookie.forever(Auth.REMEMBER_COOKIE, ctx.pendingRememberCookie()));
    }
    return response;
  }

  private @Nullable Authenticatable resolveUser(Request request, Session session) {
    if (AuthContext.ACTING_AS.isBound()) {
      return AuthContext.ACTING_AS.get();
    }
    String userId = session.string(Auth.SESSION_USER_ID);
    if (userId != null) {
      U user = provider.findById(userId);
      String fp = session.string(Auth.SESSION_PASSWORD_FP);
      if (user != null && fp != null && Auth.matchesPasswordFingerprint(user.authPassword(), fp)) {
        return user;
      }
      // User was deleted, suspended, or their password changed on another device -> clear auth.
      session.forget(Auth.SESSION_USER_ID, Auth.SESSION_PASSWORD_FP);
      TwoFactor.forget(session);
      session.setUserId(null);
      return null;
    }
    String remember = request.cookie(Auth.REMEMBER_COOKIE);
    if (remember != null) {
      return recallFromRememberCookie(remember, session);
    }
    return null;
  }

  private @Nullable Authenticatable recallFromRememberCookie(String raw, Session session) {
    int first = raw.indexOf('|');
    if (first <= 0) {
      return null;
    }
    int second = raw.indexOf('|', first + 1);
    if (second <= first + 1 || second >= raw.length() - 1) {
      return null;
    }
    String id = raw.substring(0, first);
    String token = raw.substring(first + 1, second);
    String fp = raw.substring(second + 1);
    U user = provider.findById(id);
    if (user == null) {
      return null;
    }
    String storedToken = user.authRememberToken();
    if (storedToken == null || storedToken.isEmpty()) {
      return null;
    }
    boolean tokenMatches = MessageDigest.isEqual(
        storedToken.getBytes(StandardCharsets.UTF_8),
        token.getBytes(StandardCharsets.UTF_8));
    if (!tokenMatches || !Auth.matchesPasswordFingerprint(user.authPassword(), fp)) {
      return null;
    }
    // Re-hydrate the session cleanly from the valid remember-me cookie.
    session.regenerate();
    TwoFactor.beforeLogin(session, user.authIdentifier());
    session.put(Auth.SESSION_USER_ID, user.authIdentifier());
    session.put(Auth.SESSION_PASSWORD_FP, Auth.passwordFingerprint(user.authPassword()));
    session.setUserId(user.authIdentifier());
    return user;
  }
}
