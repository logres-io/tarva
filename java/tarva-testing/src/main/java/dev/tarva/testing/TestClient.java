package dev.tarva.testing;

import dev.tarva.auth.Auth;
import dev.tarva.auth.Authenticatable;
import dev.tarva.cookie.CookieCipher;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.http.Headers;
import dev.tarva.http.HeadersBuilder;
import dev.tarva.http.Method;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.http.UploadedFile;
import dev.tarva.json.Json;
import dev.tarva.routing.MiddlewareBypass;
import dev.tarva.session.SessionManager;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Sends requests straight to an application, with no server and no sockets. Each request runs
/// on its own virtual thread, as it would behind the real server.
///
/// Acts as one browser: cookies received in responses are kept and sent on subsequent requests,
/// and `Sec-Fetch-Site: same-origin` is sent by default so form posts pass CSRF protection without
/// manually echoing a token. Call [#newBrowser()] to start a second isolated browser session.
///
/// ```java
/// TestClient http = TestClient.of(app);
/// http.get("/posts/1").assertOk().assertJsonPath("title", "Hello");
/// http.postJson("/posts", Map.of("title", "Hi")).assertCreated().assertJsonPath("user_id", 1);
/// http.withSession(Map.of("coupon", "SAVE10")).postForm("/checkout", Map.of("item", "1"))
///     .assertRedirect("/orders").assertSessionHas("status", "Order placed!");
/// ```
public final class TestClient {

  private final Application app;
  private final Map<String, String> headers;
  private final Set<String> removedHeaders;
  private final TestCookieJar cookies;
  private final @Nullable Authenticatable actingUser;
  private final String remoteAddress;
  private final boolean followRedirects;
  private final boolean withoutExceptionHandling;
  private final MiddlewareBypass middlewareBypass;

  private TestClient(
      Application app,
      Map<String, String> headers,
      Set<String> removedHeaders,
      TestCookieJar cookies,
      @Nullable Authenticatable actingUser,
      String remoteAddress,
      boolean followRedirects,
      boolean withoutExceptionHandling,
      MiddlewareBypass middlewareBypass) {
    this.app = app;
    this.headers = headers;
    this.removedHeaders = removedHeaders;
    this.cookies = cookies;
    this.actingUser = actingUser;
    this.remoteAddress = remoteAddress;
    this.followRedirects = followRedirects;
    this.withoutExceptionHandling = withoutExceptionHandling;
    this.middlewareBypass = middlewareBypass;
  }

  public static TestClient of(Application app) {
    return new TestClient(
        app,
        Map.of(),
        Set.of(),
        new TestCookieJar(),
        null,
        "127.0.0.1",
        false,
        false,
        MiddlewareBypass.NONE);
  }

  /// A fresh browser with its own empty cookie jar against the same application.
  public TestClient newBrowser() {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        new TestCookieJar(),
        null,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass);
  }

  /// A client sharing this browser's cookies that sends requests from `ip`.
  public TestClient withIp(String ip) {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        ip,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass);
  }

  /// A client sharing this browser's cookies that authenticates requests as `user` (works on both
  /// `AuthSession` routes and stateless `AuthVia` guards without running the guard).
  public TestClient actingAs(Authenticatable user) {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        user,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass);
  }

  /// Sends `Authorization: Bearer <token>` on every request.
  public TestClient withToken(String token) {
    return withHeader("Authorization", "Bearer " + token);
  }

  /// Sends HTTP Basic authentication on every request.
  public TestClient withBasicAuth(String username, String password) {
    String encoded =
        Base64.getEncoder()
            .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    return withHeader("Authorization", "Basic " + encoded);
  }

  /// Sends all headers in `extra` on every request.
  public TestClient withHeaders(Map<String, String> extra) {
    TestClient next = this;
    for (Map.Entry<String, String> e : extra.entrySet()) {
      next = next.withHeader(e.getKey(), e.getValue());
    }
    return next;
  }

  /// Automatically follows 3xx redirect responses up to 10 hops (matching Laravel's `followingRedirects()`).
  public TestClient followingRedirects() {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        true,
        withoutExceptionHandling,
        middlewareBypass);
  }

  /// Lets unhandled exceptions propagate directly out of `TestClient` calls instead of rendering
  /// HTTP error responses (matching Laravel's `withoutExceptionHandling()`).
  public TestClient withoutExceptionHandling() {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        true,
        middlewareBypass);
  }

  /// Re-enables standard HTTP exception rendering after [#withoutExceptionHandling()].
  public TestClient withExceptionHandling() {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        false,
        middlewareBypass);
  }

  /// Bypasses all global and route middleware for requests sent by this client (matching Laravel's
  /// `withoutMiddleware()`).
  public TestClient withoutMiddleware() {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        MiddlewareBypass.ALL);
  }

  /// Bypasses middleware whose runtime class is an instance of any class in `middlewareClasses`
  /// (matching Laravel's `withoutMiddleware(Throttle::class)`).
  public TestClient withoutMiddleware(Class<?>... middlewareClasses) {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass.withExcludedClasses(middlewareClasses));
  }

  /// Bypasses route middleware resolved through any of the given alias or group names (including
  /// parameterized alias base names such as `"throttle"`).
  public TestClient withoutMiddleware(String... aliases) {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass.withExcludedAliases(aliases));
  }

  /// Re-enables all middleware after [#withoutMiddleware()].
  public TestClient withMiddleware() {
    return new TestClient(
        app,
        headers,
        removedHeaders,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        MiddlewareBypass.NONE);
  }

  /// A client sharing this browser's cookies that sends `name: value` on every request.
  public TestClient withHeader(String name, String value) {
    Map<String, String> next = new LinkedHashMap<>(headers);
    next.put(name, value);
    Set<String> nextRemoved = new LinkedHashSet<>(removedHeaders);
    nextRemoved.remove(name.toLowerCase(Locale.ROOT));
    return new TestClient(
        app,
        next,
        nextRemoved,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass);
  }

  /// A client sharing this browser's cookies that omits a default or previously set header (such
  /// as `Sec-Fetch-Site` when testing CSRF token validation).
  public TestClient withoutHeader(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    Map<String, String> next = new LinkedHashMap<>(headers);
    next.entrySet().removeIf(e -> e.getKey().equalsIgnoreCase(name));
    Set<String> nextRemoved = new LinkedHashSet<>(removedHeaders);
    nextRemoved.add(lower);
    return new TestClient(
        app,
        next,
        nextRemoved,
        cookies,
        actingUser,
        remoteAddress,
        followRedirects,
        withoutExceptionHandling,
        middlewareBypass);
  }

  /// Sets the `Referer` header, matching Laravel's `from("/posts/create")`.
  public TestClient from(String referer) {
    return withHeader("Referer", referer);
  }

  /// Stores a cookie in this browser's jar. When the app has an [Encrypter], encrypts the value
  /// with name binding so `EncryptCookies` middleware accepts it.
  public TestClient withCookie(String name, String value) {
    Encrypter encrypter = findEncrypter();
    String wire = encrypter != null ? CookieCipher.encrypt(encrypter, name, value) : value;
    cookies.put(name, wire);
    return this;
  }

  /// Stores an unencrypted raw cookie value in this browser's jar (useful for cookies excluded
  /// from encryption or for testing tampered cookies).
  public TestClient withRawCookie(String name, String rawValue) {
    cookies.put(name, rawValue);
    return this;
  }

  /// Alias for [#withRawCookie(String, String)], matching Laravel's `withUnencryptedCookie`.
  public TestClient withUnencryptedCookie(String name, String rawValue) {
    return withRawCookie(name, rawValue);
  }

  /// Seeds session data in the app's [SessionManager] and attaches the session cookie to this
  /// browser's jar.
  public TestClient withSession(Map<String, ?> values) {
    SessionManager manager = findSessionManager();
    if (manager == null) {
      throw new IllegalStateException(
          "withSession requires SessionManager to be registered on the application");
    }
    Map<String, @Nullable Object> copy = new LinkedHashMap<>(values);
    String cookieValue = manager.seed(copy);
    return withCookie(manager.config().cookieName(), cookieValue);
  }

  public TestResponse get(String target) {
    return send(Method.GET, target, new byte[0], null);
  }

  public TestResponse head(String target) {
    return send(Method.HEAD, target, new byte[0], null);
  }

  public TestResponse delete(String target) {
    return send(Method.DELETE, target, new byte[0], null);
  }

  public TestResponse options(String target) {
    return send(Method.OPTIONS, target, new byte[0], null);
  }

  /// A POST with a plain-text body.
  public TestResponse post(String target, String body) {
    return send(Method.POST, target, body.getBytes(StandardCharsets.UTF_8), "text/plain");
  }

  /// A PUT with a plain-text body.
  public TestResponse put(String target, String body) {
    return send(Method.PUT, target, body.getBytes(StandardCharsets.UTF_8), "text/plain");
  }

  /// A PATCH with a plain-text body.
  public TestResponse patch(String target, String body) {
    return send(Method.PATCH, target, body.getBytes(StandardCharsets.UTF_8), "text/plain");
  }

  /// A POST with an `application/x-www-form-urlencoded` body.
  public TestResponse postForm(String target, Map<String, String> fields) {
    return send(Method.POST, target, encodeForm(fields), "application/x-www-form-urlencoded");
  }

  /// A POST with a `multipart/form-data` body carrying text fields and uploaded files.
  public TestResponse postMultipart(
      String target, Map<String, String> fields, List<UploadedFile> files) {
    String boundary = "----TarvaTestBoundary7MA4YWxkTrZu0gW";
    ByteArrayOutputStream out = new ByteArrayOutputStream(512);
    for (Map.Entry<String, String> e : fields.entrySet()) {
      writeAscii(out, "--" + boundary + "\r\n");
      writeAscii(out, "Content-Disposition: form-data; name=\"" + e.getKey() + "\"\r\n\r\n");
      byte[] val = e.getValue().getBytes(StandardCharsets.UTF_8);
      out.write(val, 0, val.length);
      writeAscii(out, "\r\n");
    }
    for (UploadedFile file : files) {
      writeAscii(out, "--" + boundary + "\r\n");
      writeAscii(
          out,
          "Content-Disposition: form-data; name=\"" + file.fieldName()
              + "\"; filename=\"" + file.originalName() + "\"\r\n");
      writeAscii(out, "Content-Type: " + file.clientContentType() + "\r\n\r\n");
      byte[] bytes = file.bytes();
      out.write(bytes, 0, bytes.length);
      writeAscii(out, "\r\n");
    }
    writeAscii(out, "--" + boundary + "--\r\n");
    return send(Method.POST, target, out.toByteArray(), "multipart/form-data; boundary=" + boundary);
  }

  private static void writeAscii(ByteArrayOutputStream out, String text) {
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    out.write(bytes, 0, bytes.length);
  }

  /// A PUT with an `application/x-www-form-urlencoded` body.
  public TestResponse putForm(String target, Map<String, String> fields) {
    return send(Method.PUT, target, encodeForm(fields), "application/x-www-form-urlencoded");
  }

  /// A PATCH with an `application/x-www-form-urlencoded` body.
  public TestResponse patchForm(String target, Map<String, String> fields) {
    return send(Method.PATCH, target, encodeForm(fields), "application/x-www-form-urlencoded");
  }

  /// A GET asking for JSON (`Accept: application/json`), as Laravel's `getJson`.
  public TestResponse getJson(String target) {
    return acceptingJson().send(Method.GET, target, new byte[0], null);
  }

  /// A POST of `body` written as JSON, asking for JSON back, as Laravel's `postJson`.
  public TestResponse postJson(String target, Object body) {
    return json(Method.POST, target, body);
  }

  /// A PUT of `body` written as JSON, asking for JSON back, as Laravel's `putJson`.
  public TestResponse putJson(String target, Object body) {
    return json(Method.PUT, target, body);
  }

  /// A PATCH of `body` written as JSON, asking for JSON back, as Laravel's `patchJson`.
  public TestResponse patchJson(String target, Object body) {
    return json(Method.PATCH, target, body);
  }

  /// A DELETE with no body, asking for JSON back, as Laravel's `deleteJson`.
  public TestResponse deleteJson(String target) {
    return acceptingJson().send(Method.DELETE, target, new byte[0], null);
  }

  /// A DELETE of `body` written as JSON, asking for JSON back.
  public TestResponse deleteJson(String target, Object body) {
    return json(Method.DELETE, target, body);
  }

  /// A request whose body is a value written as JSON, asking for JSON back.
  public TestResponse json(Method method, String target, Object body) {
    return acceptingJson().send(method, target, Json.bytes(body), "application/json");
  }

  private TestClient acceptingJson() {
    return withHeader("Accept", "application/json");
  }

  /// A client sharing this browser's cookies that visits as Inertia's client does, so a page
  /// answers with its JSON rather than the root view. `version` is the asset version the
  /// client holds; a `GET` with another version than the server's gets a `409`.
  public TestClient asInertia(String version) {
    return withHeader("X-Inertia", "true")
        .withHeader("X-Inertia-Version", version)
        .withHeader("X-Requested-With", "XMLHttpRequest")
        .withHeader("Accept", "text/html, application/xhtml+xml");
  }

  /// Any request.
  public TestResponse send(Method method, String target, byte[] body, @Nullable String contentType) {
    HeadersBuilder h = Headers.builder(headers.size() + 4);
    if (!hasHeader("Host") && !removedHeaders.contains("host")) {
      h.add("Host", "localhost");
    }
    if (!hasHeader("Sec-Fetch-Site") && !removedHeaders.contains("sec-fetch-site")) {
      h.add("Sec-Fetch-Site", "same-origin");
    }
    String cookieHeader = cookies.toCookieHeader();
    if (cookieHeader != null && !hasHeader("Cookie")) {
      h.add("Cookie", cookieHeader);
    }
    headers.forEach(h::add);
    if (contentType != null) {
      h.add("Content-Type", contentType);
    }
    Request request = Request.of(method, target, h.build(), body, remoteAddress);
    Response response = onVirtualThread(request);
    cookies.absorb(response.cookies());
    int hops = 0;
    while (followRedirects
        && response.status() >= 300
        && response.status() < 400
        && hops < 10) {
      String location = response.header("Location");
      if (location == null || location.isEmpty()) {
        break;
      }
      hops++;
      Method nextMethod =
          (response.status() == 307 || response.status() == 308) ? method : Method.GET;
      byte[] nextBody = (nextMethod == Method.GET) ? new byte[0] : body;
      String nextCt = (nextMethod == Method.GET) ? null : contentType;
      HeadersBuilder nextH = Headers.builder(headers.size() + 4);
      if (!hasHeader("Host") && !removedHeaders.contains("host")) {
        nextH.add("Host", "localhost");
      }
      if (!hasHeader("Sec-Fetch-Site") && !removedHeaders.contains("sec-fetch-site")) {
        nextH.add("Sec-Fetch-Site", "same-origin");
      }
      String nextCookie = cookies.toCookieHeader();
      if (nextCookie != null && !hasHeader("Cookie")) {
        nextH.add("Cookie", nextCookie);
      }
      headers.forEach(nextH::add);
      if (nextCt != null) {
        nextH.add("Content-Type", nextCt);
      }
      response = onVirtualThread(Request.of(nextMethod, location, nextH.build(), nextBody, remoteAddress));
      cookies.absorb(response.cookies());
    }
    return new TestResponse(response, findEncrypter(), findSessionManager(), cookies, this);
  }

  private boolean hasHeader(String name) {
    for (String key : headers.keySet()) {
      if (key.equalsIgnoreCase(name)) {
        return true;
      }
    }
    return false;
  }

  private @Nullable Encrypter findEncrypter() {
    try {
      return app.call(() -> Encrypter.KEY.isBound() ? Encrypter.KEY.get() : null);
    } catch (Exception e) {
      return null;
    }
  }

  private @Nullable SessionManager findSessionManager() {
    try {
      return app.call(() -> SessionManager.KEY.isBound() ? SessionManager.KEY.get() : null);
    } catch (Exception e) {
      return null;
    }
  }

  private static byte[] encodeForm(Map<String, String> fields) {
    StringBuilder sb = new StringBuilder();
    boolean first = true;
    for (Map.Entry<String, String> entry : fields.entrySet()) {
      if (!first) {
        sb.append('&');
      }
      sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
      first = false;
    }
    return sb.toString().getBytes(StandardCharsets.UTF_8);
  }

  private Response onVirtualThread(Request request) {
    @Nullable Response[] out = new Response[1];
    @Nullable Throwable[] err = new Throwable[1];
    Thread t = Thread.ofVirtual().name("test-request").start(() -> {
      try {
        Callable<Response> dispatch =
            actingUser != null
                ? () -> Auth.withActingAs(actingUser, () -> app.handle(request))
                : () -> app.handle(request);
        ScopedValue.Carrier carrier = null;
        if (withoutExceptionHandling) {
          carrier = ScopedValue.where(Application.PROPAGATE_EXCEPTIONS, Boolean.TRUE);
        }
        if (!middlewareBypass.isEmpty()) {
          carrier =
              carrier == null
                  ? ScopedValue.where(MiddlewareBypass.CURRENT, middlewareBypass)
                  : carrier.where(MiddlewareBypass.CURRENT, middlewareBypass);
        }
        out[0] = carrier != null ? carrier.call(dispatch::call) : dispatch.call();
      } catch (Throwable thrown) {
        err[0] = thrown;
      }
    });
    try {
      t.join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError("interrupted while waiting for " + request, e);
    }
    if (err[0] != null) {
      if (err[0] instanceof RuntimeException re) {
        throw re;
      }
      if (err[0] instanceof Error e) {
        throw e;
      }
      throw new RuntimeException(err[0]);
    }
    Response r = out[0];
    if (r == null) {
      throw new AssertionError("no response for " + request);
    }
    return r;
  }
}
