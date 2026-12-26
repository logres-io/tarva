package dev.tarva.auth;

import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Current;
import dev.tarva.foundation.Redirect;
import dev.tarva.hash.Hasher;
import dev.tarva.hash.PasswordHash;
import dev.tarva.http.HttpException;
import dev.tarva.http.Response;
import dev.tarva.session.Session;
import dev.tarva.session.SessionManager;
import dev.tarva.validation.Rule;
import dev.tarva.validation.ValidationException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/// Static entry point for authentication and authorization, matching Laravel Go's `auth.` package
/// and Laravel's `Auth::` facade.
public final class Auth {

  static final String SESSION_USER_ID = "_auth_id";
  static final String SESSION_PASSWORD_FP = "_auth_pwd_fp";
  static final String SESSION_INTENDED_URL = "_url.intended";
  public static final String REMEMBER_COOKIE = "remember_web";

  private static final HexFormat HEX = HexFormat.of();

  private static final Rule CURRENT_PASSWORD = ctx -> {
    if (ctx.value() == null || !ctx.value().isScalar()) {
      return;
    }
    String candidate = ctx.value().text();
    Authenticatable current = currentUser();
    if (candidate == null || current == null || !Hasher.KEY.get().check(candidate, current.authPassword())) {
      ctx.fail("The password is incorrect.");
    }
  };

  private Auth() {}

  /// The currently authenticated user cast to `type`, or `null` for a guest.
  public static <U extends Authenticatable> @Nullable U user(Class<U> type) {
    Authenticatable current = currentUser();
    if (current == null) {
      return null;
    }
    if (!type.isInstance(current)) {
      throw new IllegalStateException(
          "authenticated user is a " + current.getClass().getName() + ", not " + type.getName());
    }
    return type.cast(current);
  }

  /// The currently authenticated user cast to `type`; throws 401 when nobody is logged in.
  public static <U extends Authenticatable> U requireUser(Class<U> type) {
    U u = user(type);
    if (u == null) {
      throw HttpException.unauthorized();
    }
    return u;
  }

  /// Whether a user is currently logged in.
  public static boolean check() {
    return currentUser() != null;
  }

  /// Whether no user is currently logged in.
  public static boolean guest() {
    return !check();
  }

  /// The logged-in user's identifier, or `null` for a guest.
  public static @Nullable String id() {
    Authenticatable current = currentUser();
    return current == null ? null : current.authIdentifier();
  }

  /// Checks credentials without logging the user in. Uses a dummy bcrypt check when no user matches
  /// so timing does not leak account existence, and automatically upgrades hashes when
  /// `BCRYPT_ROUNDS` has changed.
  @SuppressWarnings("unchecked")
  public static <U extends Authenticatable> @Nullable U validate(
      Class<U> type, String login, String password) {
    AuthContext ctx = requireSessionContext();
    UserProvider<U> provider = (UserProvider<U>) requireProvider(ctx);
    Hasher hasher = Hasher.KEY.get();
    U found = provider.findByCredentials(login);
    if (found == null) {
      hasher.checkDummy(password);
      return null;
    }
    if (!hasher.check(password, found.authPassword())) {
      return null;
    }
    if (hasher.needsRehash(found.authPassword())) {
      PasswordHash upgraded = hasher.make(password);
      provider.updatePassword(found, upgraded.value());
      U refreshed = provider.findById(found.authIdentifier());
      if (refreshed != null) {
        found = refreshed;
      }
    }
    if (!type.isInstance(found)) {
      throw new IllegalStateException(
          "provider returned " + found.getClass().getName() + ", expected " + type.getName());
    }
    return found;
  }

  /// Validates credentials and logs the user in (regenerating the session ID and optionally setting
  /// the 400-day `remember_web` cookie). Throws a [ValidationException] on the configured username
  /// field (`email` by default) when credentials do not match.
  public static Authenticatable attempt(String login, String password, boolean remember) {
    AuthContext ctx = requireSessionContext();
    Authenticatable found = validate(Authenticatable.class, login, password);
    if (found == null) {
      throw ValidationException.withMessages(
          ctx.usernameField(), "These credentials do not match our records.");
    }
    login(found, remember);
    return found;
  }

  public static Authenticatable attempt(String login, String password) {
    return attempt(login, password, false);
  }

  /// Logs `user` into the current session, regenerating the session ID and CSRF token.
  ///
  /// With `remember`, this device stays logged in next to the user's other remembered devices,
  /// until the user logs out on any of them or the password changes.
  @SuppressWarnings("unchecked")
  public static void login(Authenticatable user, boolean remember) {
    AuthContext ctx = requireSessionContext();
    Session session = Session.current();
    session.regenerate();
    TwoFactor.beforeLogin(session, user.authIdentifier());
    session.put(SESSION_USER_ID, user.authIdentifier());
    session.put(SESSION_PASSWORD_FP, passwordFingerprint(user.authPassword()));
    session.setUserId(user.authIdentifier());
    ctx.setUser(user);
    if (remember) {
      String token = rememberToken((UserProvider<Authenticatable>) ctx.provider(), user);
      String cookieValue =
          user.authIdentifier() + "|" + token + "|" + passwordFingerprint(user.authPassword());
      ctx.queueRememberCookie(cookieValue);
    }
  }

  public static void login(Authenticatable user) {
    login(user, false);
  }

  /// The user's stored token, so that the cookies of other devices stay valid, or a new one.
  private static String rememberToken(
      @Nullable UserProvider<Authenticatable> provider, Authenticatable user) {
    if (provider != null) {
      // Read again: `user` may have been loaded before a logout cleared the token.
      Authenticatable stored = provider.findById(user.authIdentifier());
      String existing = stored == null ? null : stored.authRememberToken();
      if (existing != null && !existing.isBlank()) {
        return existing;
      }
    }
    String token = Session.generateToken();
    if (provider != null) {
      provider.updateRememberToken(user, token);
    }
    return token;
  }

  /// Logs out the current user: clears their remember token, which ends the `remember_web` cookies
  /// of all their devices, invalidates the session and expires this device's cookie.
  @SuppressWarnings("unchecked")
  public static void logout() {
    AuthContext ctx = requireSessionContext();
    Authenticatable current = ctx.user();
    if (current != null && ctx.provider() != null) {
      UserProvider<Authenticatable> provider = (UserProvider<Authenticatable>) ctx.provider();
      provider.updateRememberToken(current, null);
    }
    ctx.setUser(null);
    ctx.queueForgetRememberCookie();
    Session.current().invalidate();
  }

  /// Hashes `newPassword`, stores it on the current user, updates the current session's password
  /// fingerprint so this device stays signed in, and logs out all other sessions and remember
  /// cookies.
  @SuppressWarnings("unchecked")
  public static void updatePassword(String newPassword) {
    AuthContext ctx = requireSessionContext();
    Authenticatable current = ctx.user();
    if (current == null) {
      throw HttpException.unauthorized();
    }
    UserProvider<Authenticatable> provider = (UserProvider<Authenticatable>) requireProvider(ctx);
    PasswordHash hashed = Hasher.KEY.get().make(newPassword);
    provider.updatePassword(current, hashed.value());
    provider.updateRememberToken(current, null);
    Session session = Session.current();
    session.put(SESSION_PASSWORD_FP, passwordFingerprint(hashed.value()));
    if (SessionManager.KEY.isBound()) {
      SessionManager.KEY.get().store().destroyOthers(current.authIdentifier(), session.id());
    }
    Authenticatable refreshed = provider.findById(current.authIdentifier());
    if (refreshed != null) {
      ctx.setUser(refreshed);
    }
  }

  /// Redirects to the URL the user originally tried to visit before [Authenticate] sent them to
  /// login, or `fallback` if none was saved.
  public static Response redirectIntended(String fallback) {
    if (Session.isBound()) {
      String intended = Session.current().pull(SESSION_INTENDED_URL, String.class);
      if (isSafeRelativeRedirect(intended)) {
        return Redirect.to(intended);
      }
    }
    return Redirect.to(fallback);
  }

  static boolean isSafeRelativeRedirect(@Nullable String url) {
    if (url == null || !url.startsWith("/") || url.startsWith("//")) {
      return false;
    }
    for (int i = 0; i < url.length(); i++) {
      char c = url.charAt(i);
      if (c == '\\' || c == '\r' || c == '\n' || c < 0x20 || c == 0x7F) {
        return false;
      }
    }
    return true;
  }

  /// [#redirectIntended(String)] falling back to a named route.
  public static Response redirectIntendedRoute(String routeName, Object... params) {
    return redirectIntended(Current.urls().route(routeName, params));
  }

  // ---- Authorization ----------------------------------------------------------------------

  /// Evaluates `ability` for the current user, throwing an [HttpException] (403/404/custom) when
  /// denied. Guests are denied with 403 without running `ability`.
  public static <U extends Authenticatable> void authorize(Class<U> userType, Ability<U> ability) {
    checkAbility(userType, ability).ensureAllowed();
  }

  /// Evaluates `ability` for the current user (or `null` for a guest), throwing when denied.
  public static <U extends Authenticatable> void authorizeGuest(
      Class<U> userType, GuestAbility<U> ability) {
    checkGuestAbility(userType, ability).ensureAllowed();
  }

  /// Returns the [AuthResponse] for `ability` (useful inside `FormRequest.authorize()`).
  public static <U extends Authenticatable> AuthResponse checkAbility(
      Class<U> userType, Ability<U> ability) {
    U current = user(userType);
    if (current == null) {
      return AuthResponse.deny();
    }
    return ability.decide(current);
  }

  /// Returns the [AuthResponse] for `ability`, passing `null` for guests.
  public static <U extends Authenticatable> AuthResponse checkGuestAbility(
      Class<U> userType, GuestAbility<U> ability) {
    return ability.decide(user(userType));
  }

  /// Whether the current user is permitted by `ability`.
  public static <U extends Authenticatable> boolean can(Class<U> userType, Ability<U> ability) {
    return checkAbility(userType, ability).allowed();
  }

  /// Whether the current user (or guest) is permitted by `ability`.
  public static <U extends Authenticatable> boolean canGuest(
      Class<U> userType, GuestAbility<U> ability) {
    return checkGuestAbility(userType, ability).allowed();
  }

  /// Whether the current user is denied by `ability`.
  public static <U extends Authenticatable> boolean cannot(Class<U> userType, Ability<U> ability) {
    return !can(userType, ability);
  }

  /// Whether the current user (or guest) is denied by `ability`.
  public static <U extends Authenticatable> boolean cannotGuest(
      Class<U> userType, GuestAbility<U> ability) {
    return !canGuest(userType, ability);
  }

  /// Validation rule verifying that a field matches the currently logged-in user's password.
  public static Rule currentPasswordRule() {
    return CURRENT_PASSWORD;
  }

  // ---- Scoped user execution (jobs, commands, tests) --------------------------------------

  /// Runs `work` with `user` bound as the authenticated user (for queued jobs, listeners and
  /// commands).
  public static <T> T withUser(Authenticatable user, Callable<T> work) throws Exception {
    AuthContext ctx = new AuthContext(user, null, "email", false);
    return ScopedValue.where(AuthContext.CURRENT, ctx).call(work::call);
  }

  /// [#withUser(Authenticatable, Callable)] for work with no return value.
  public static void withUser(Authenticatable user, Runnable work) {
    AuthContext ctx = new AuthContext(user, null, "email", false);
    ScopedValue.where(AuthContext.CURRENT, ctx).run(work);
  }

  /// Runs a test request with `user` acting as the authenticated user across session and stateless
  /// guards (used by `TestClient.actingAs`).
  public static <T> T withActingAs(Authenticatable user, Supplier<T> work) {
    return ScopedValue.where(AuthContext.ACTING_AS, user).call(work::get);
  }

  static @Nullable Authenticatable currentUser() {
    if (AuthContext.CURRENT.isBound()) {
      return AuthContext.CURRENT.get().user();
    }
    if (AuthContext.ACTING_AS.isBound()) {
      return AuthContext.ACTING_AS.get();
    }
    return null;
  }

  static String passwordFingerprint(String passwordHash) {
    if (Encrypter.KEY.isBound()) {
      return Encrypter.KEY.get().hmacHex("auth-pwd:" + passwordHash);
    }
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(passwordHash.getBytes(StandardCharsets.UTF_8));
      return HEX.formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static boolean matchesPasswordFingerprint(String passwordHash, String fingerprint) {
    if (Encrypter.KEY.isBound()) {
      return Encrypter.KEY.get().verifyHmacHex("auth-pwd:" + passwordHash, fingerprint);
    }
    return MessageDigest.isEqual(
        passwordFingerprint(passwordHash).getBytes(StandardCharsets.US_ASCII),
        fingerprint.getBytes(StandardCharsets.US_ASCII));
  }

  private static AuthContext requireSessionContext() {
    if (!AuthContext.CURRENT.isBound() || !AuthContext.CURRENT.get().isSessionBacked()) {
      throw new IllegalStateException(
          "session authentication is not active on this route: add AuthSession after StartSession");
    }
    return AuthContext.CURRENT.get();
  }

  private static UserProvider<?> requireProvider(AuthContext ctx) {
    UserProvider<?> provider = ctx.provider();
    if (provider == null) {
      throw new IllegalStateException("no UserProvider configured for authentication");
    }
    return provider;
  }
}
