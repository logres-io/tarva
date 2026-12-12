package io.belac.larajava.http;

import io.belac.larajava.cookie.CookieCipher;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.session.Session;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.validation.InputData;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Cross-site request forgery protection for routes in the `web` middleware group, matching
/// Laravel Go's `ValidateCSRFToken` and Laravel Rust's `PreventRequestForgery`.
///
/// Verification runs in two steps for non-safe methods (`POST`, `PUT`, `PATCH`, `DELETE`):
/// 1. If `Sec-Fetch-Site` is `same-origin` (or `same-site` when [#allowSameSite()] is enabled),
///    the request passes.
/// 2. Otherwise the request must carry the session's CSRF token in the `_token` field, the
///    `X-CSRF-TOKEN` header, or the `X-XSRF-TOKEN` header (plain or encrypted). Failure answers
///    `403 Forbidden` with `X-CSRF-Error: token-mismatch`.
///
/// On every response, attaches an `XSRF-TOKEN` cookie (`HttpOnly=false`) for JavaScript clients.
public final class PreventRequestForgery implements Middleware {

  public static final String XSRF_COOKIE = "XSRF-TOKEN";

  private final List<String> except;
  private final boolean allowSameSite;

  private PreventRequestForgery(List<String> except, boolean allowSameSite) {
    this.except = except;
    this.allowSameSite = allowSameSite;
  }

  public static PreventRequestForgery defaults() {
    return new PreventRequestForgery(List.of(), false);
  }

  /// Excludes URI patterns from CSRF verification (`*` matches any sequence of characters).
  public PreventRequestForgery except(String... patterns) {
    return new PreventRequestForgery(List.of(patterns), allowSameSite);
  }

  /// Allows requests marked `Sec-Fetch-Site: same-site` (for applications spanning subdomains).
  public PreventRequestForgery allowSameSite() {
    return new PreventRequestForgery(except, true);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Session session = Session.current();
    if (!isReading(request.method()) && !isExcluded(request.path()) && !isAuthorized(request, session)) {
      throw new HttpException(
          403,
          "CSRF token mismatch.",
          List.of(new Header("X-CSRF-Error", "token-mismatch")));
    }
    Response response = next.handle(request);
    Cookie xsrf = SessionManager.KEY.isBound()
        ? SessionManager.KEY.get().buildCookie(XSRF_COOKIE, session.token(), request, false)
        : Cookie.session(XSRF_COOKIE, session.token()).withHttpOnly(false);
    return response.withCookie(xsrf);
  }

  private boolean isAuthorized(Request request, Session session) {
    String fetchSite = request.header("Sec-Fetch-Site");
    if (fetchSite != null) {
      String normalized = fetchSite.strip().toLowerCase(Locale.ROOT);
      if ("same-origin".equals(normalized) || (allowSameSite && "same-site".equals(normalized))) {
        return true;
      }
    }
    String expected = session.token();
    String candidate = tokenFromRequest(request);
    if (candidate == null || candidate.isEmpty()) {
      return false;
    }
    if (constantTimeEquals(expected, candidate)) {
      return true;
    }
    // Axios / Inertia echo the encrypted XSRF-TOKEN cookie back in X-XSRF-TOKEN.
    String xsrfHeader = request.header("X-XSRF-TOKEN");
    if (xsrfHeader != null && Encrypter.KEY.isBound()) {
      String decrypted = CookieCipher.decrypt(Encrypter.KEY.get(), XSRF_COOKIE, xsrfHeader);
      if (decrypted != null && constantTimeEquals(expected, decrypted)) {
        return true;
      }
    }
    return false;
  }

  private static @Nullable String tokenFromRequest(Request request) {
    String header = request.header("X-CSRF-TOKEN");
    if (header != null && !header.isEmpty()) {
      return header;
    }
    String xsrf = request.header("X-XSRF-TOKEN");
    if (xsrf != null && !xsrf.isEmpty()) {
      return xsrf;
    }
    if (request.body().length > 0) {
      try {
        InputData data = InputData.of(request);
        InputData field = data.get("_token");
        if (field != null && field.isScalar()) {
          return field.text();
        }
      } catch (HttpException ignored) {
        // Malformed body does not supply a CSRF token.
      }
    }
    return null;
  }

  private static boolean isReading(Method method) {
    return method == Method.GET || method == Method.HEAD || method == Method.OPTIONS;
  }

  private boolean isExcluded(String path) {
    if (except.isEmpty()) {
      return false;
    }
    String trimmed = path.startsWith("/") ? path.substring(1) : path;
    for (String pattern : except) {
      String clean = pattern.startsWith("/") ? pattern.substring(1) : pattern;
      if (globMatches(clean, trimmed)) {
        return true;
      }
    }
    return false;
  }

  private static boolean globMatches(String pattern, String value) {
    int p = 0;
    int v = 0;
    int star = -1;
    int match = 0;
    while (v < value.length()) {
      if (p < pattern.length() && pattern.charAt(p) == value.charAt(v)) {
        p++;
        v++;
      } else if (p < pattern.length() && pattern.charAt(p) == '*') {
        star = p++;
        match = v;
      } else if (star >= 0) {
        p = star + 1;
        v = ++match;
      } else {
        return false;
      }
    }
    while (p < pattern.length() && pattern.charAt(p) == '*') {
      p++;
    }
    return p == pattern.length();
  }

  private static boolean constantTimeEquals(String a, String b) {
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
}
