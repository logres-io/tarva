package io.belac.larajava.testing;

import io.belac.larajava.auth.Authenticatable;
import io.belac.larajava.cookie.CookieCipher;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.Response;
import io.belac.larajava.http.ViewBody;
import io.belac.larajava.json.Json;
import io.belac.larajava.session.SessionManager;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// A response with assertions that read like Laravel's. Each assertion returns this, so they
/// chain; a failed one throws `AssertionError` with the response body in the message.
public final class TestResponse {

  private final Response response;
  private final @Nullable Encrypter encrypter;
  private final @Nullable SessionManager sessions;
  private final @Nullable TestCookieJar jar;
  private @Nullable JsonNode json;

  TestResponse(
      Response response,
      @Nullable Encrypter encrypter,
      @Nullable SessionManager sessions,
      @Nullable TestCookieJar jar) {
    this.response = response;
    this.encrypter = encrypter;
    this.sessions = sessions;
    this.jar = jar;
  }

  public Response response() {
    return response;
  }

  public int status() {
    return response.status();
  }

  public String text() {
    return response.bodyText();
  }

  public @Nullable String header(String name) {
    return response.header(name);
  }

  /// The body parsed as JSON.
  public JsonNode json() {
    JsonNode j = json;
    if (j == null) {
      j = Json.tree(response.bodyBytes());
      json = j;
    }
    return j;
  }

  public TestResponse assertStatus(int expected) {
    if (response.status() != expected) {
      fail("expected status " + expected + " but got " + response.status());
    }
    return this;
  }

  public TestResponse assertOk() {
    return assertStatus(200);
  }

  /// `201 Created`.
  public TestResponse assertCreated() {
    return assertStatus(201);
  }

  /// `204 No Content`.
  public TestResponse assertNoContent() {
    return assertStatus(204);
  }

  /// `401 Unauthorized`.
  public TestResponse assertUnauthorized() {
    return assertStatus(401);
  }

  /// `403 Forbidden`.
  public TestResponse assertForbidden() {
    return assertStatus(403);
  }

  public TestResponse assertNotFound() {
    return assertStatus(404);
  }

  /// `422 Unprocessable Content`.
  public TestResponse assertUnprocessable() {
    return assertStatus(422);
  }

  /// `429 Too Many Requests`.
  public TestResponse assertTooManyRequests() {
    return assertStatus(429);
  }

  public TestResponse assertRedirect(String location) {
    if (response.status() < 300 || response.status() > 399) {
      fail("expected a redirect but got " + response.status());
    }
    return assertHeader("Location", location);
  }

  public TestResponse assertHeader(String name, String expected) {
    String actual = response.header(name);
    if (!expected.equals(actual)) {
      fail("expected header " + name + ": " + expected + " but got " + actual);
    }
    return this;
  }

  public TestResponse assertHeaderMissing(String name) {
    if (response.header(name) != null) {
      fail("expected no " + name + " header but got " + response.header(name));
    }
    return this;
  }

  /// The body contains this text.
  public TestResponse assertSee(String text) {
    if (!text().contains(text)) {
      fail("expected the body to contain '" + text + "'");
    }
    return this;
  }

  public TestResponse assertDontSee(String text) {
    if (text().contains(text)) {
      fail("expected the body not to contain '" + text + "'");
    }
    return this;
  }

  // ---- Cookie assertions ------------------------------------------------------------------

  /// Asserts that the response sets cookie `name` to `expected` (comparing plaintext after
  /// decrypting if `EncryptCookies` encrypted it).
  public TestResponse assertCookie(String name, String expected) {
    Cookie cookie = findCookie(name);
    if (cookie == null) {
      fail("expected cookie '" + name + "' to be set, but it was missing");
      return this;
    }
    if (cookie.isExpired()) {
      fail("expected cookie '" + name + "' to equal '" + expected + "', but it was expired");
      return this;
    }
    String actual = decryptCookieValue(name, cookie.value());
    if (!expected.equals(actual)) {
      fail("expected cookie '" + name + "' to equal '" + expected + "' but got '" + actual + "'");
    }
    return this;
  }

  /// Asserts that the response sets a non-expired cookie named `name`.
  public TestResponse assertCookiePresent(String name) {
    Cookie cookie = findCookie(name);
    if (cookie == null || cookie.isExpired()) {
      fail("expected cookie '" + name + "' to be present on the response");
    }
    return this;
  }

  /// Asserts that the response does not set a cookie named `name`.
  public TestResponse assertCookieMissing(String name) {
    if (findCookie(name) != null) {
      fail("expected cookie '" + name + "' not to be set on the response");
    }
    return this;
  }

  /// Asserts that the response deletes cookie `name` by sending an expired cookie.
  public TestResponse assertCookieExpired(String name) {
    Cookie cookie = findCookie(name);
    if (cookie == null || !cookie.isExpired()) {
      fail("expected cookie '" + name + "' to be expired on the response");
    }
    return this;
  }

  // ---- Session assertions -----------------------------------------------------------------

  /// Asserts that `key` (supports dot notation) exists in the session after this request.
  public TestResponse assertSessionHas(String key) {
    Object value = readSessionPath(key);
    if (value == null) {
      fail("expected session to have key '" + key + "'");
    }
    return this;
  }

  /// Asserts that `key` (supports dot notation) in the session equals `expected`.
  public TestResponse assertSessionHas(String key, @Nullable Object expected) {
    Object value = readSessionPath(key);
    if (expected == null) {
      if (value != null) {
        fail("expected session key '" + key + "' to be null but got " + value);
      }
      return this;
    }
    if (value == null) {
      fail("expected session key '" + key + "' to equal " + expected + " but it was missing");
      return this;
    }
    JsonNode actualNode = Json.mapper().valueToTree(value);
    JsonNode expectedNode = Json.mapper().valueToTree(expected);
    boolean same = actualNode.isNumber() && expectedNode.isNumber()
        ? actualNode.decimalValue().compareTo(expectedNode.decimalValue()) == 0
        : actualNode.equals(expectedNode);
    if (!same) {
      fail("expected session key '" + key + "' to equal " + expectedNode + " but got " + actualNode);
    }
    return this;
  }

  /// Asserts that `key` (supports dot notation) is absent from the session after this request.
  public TestResponse assertSessionMissing(String key) {
    Object value = readSessionPath(key);
    if (value != null) {
      fail("expected session key '" + key + "' to be missing but got " + value);
    }
    return this;
  }

  /// Asserts that the session has flashed validation errors for each of `fields`.
  public TestResponse assertSessionHasErrors(String... fields) {
    Object raw = readSessionPath("_errors");
    if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
      fail("expected session to have validation errors, but none were flashed");
      return this;
    }
    for (String field : fields) {
      if (!map.containsKey(field)) {
        fail("expected session validation error for '" + field + "' but had " + map.keySet());
      }
    }
    return this;
  }

  // ---- Authentication assertions ----------------------------------------------------------

  /// Asserts that the session holds a logged-in user after this request.
  public TestResponse assertAuthenticated() {
    if (readSessionPath("_auth_id") == null) {
      fail("expected an authenticated session, but the user is a guest");
    }
    return this;
  }

  /// Asserts that the session holds the given logged-in user after this request.
  public TestResponse assertAuthenticatedAs(Authenticatable user) {
    Object actual = readSessionPath("_auth_id");
    if (!user.authIdentifier().equals(actual)) {
      fail("expected session authenticated as '" + user.authIdentifier()
          + "' but got '" + actual + "'");
    }
    return this;
  }

  /// Asserts that the session holds no logged-in user after this request.
  public TestResponse assertGuest() {
    Object actual = readSessionPath("_auth_id");
    if (actual != null) {
      fail("expected guest session, but authenticated as '" + actual + "'");
    }
    return this;
  }

  // ---- JSON & validation assertions -------------------------------------------------------

  /// The JSON value at a dotted path equals the expected value: `assertJsonPath("data.0.id", 7)`.
  /// Numbers compare by value, so `7`, `7L` and `7.0` are equal. `null` expects a JSON `null`
  /// there: an absent path fails (use [#assertJsonMissingPath(String)] for that).
  public TestResponse assertJsonPath(String path, @Nullable Object expected) {
    JsonNode node = at(path);
    if (node == null || node.isMissingNode()) {
      fail("no JSON value at '" + path + "'"
          + (expected == null ? " (the path is absent; expected it to be null)" : ""));
      return this;
    }
    if (expected == null) {
      if (!node.isNull()) {
        fail("expected null at '" + path + "' but got " + node);
      }
      return this;
    }
    JsonNode want = Json.mapper().valueToTree(expected);
    boolean same = node.isNumber() && want.isNumber()
        ? node.decimalValue().compareTo(want.decimalValue()) == 0
        : node.equals(want);
    if (!same) {
      fail("expected " + want + " at '" + path + "' but got " + node);
    }
    return this;
  }

  /// A JSON value exists at a dotted path.
  public TestResponse assertJsonHas(String path) {
    JsonNode node = at(path);
    if (node == null || node.isMissingNode()) {
      fail("no JSON value at '" + path + "'");
    }
    return this;
  }

  /// Nothing is at a dotted path, not even `null`: `assertJsonMissingPath("user")` for a
  /// relationship that was not loaded.
  public TestResponse assertJsonMissingPath(String path) {
    JsonNode node = at(path);
    if (node != null && !node.isMissingNode()) {
      fail("expected no JSON value at '" + path + "' but got " + node);
    }
    return this;
  }

  /// The JSON array (or object) at a dotted path has `count` items:
  /// `assertJsonCount("data", 15)`.
  public TestResponse assertJsonCount(String path, int count) {
    JsonNode node = at(path);
    if (node == null || node.isMissingNode()) {
      fail("no JSON value at '" + path + "'");
      return this;
    }
    if (!node.isContainer()) {
      fail("expected an array at '" + path + "' but got " + node);
    }
    if (node.size() != count) {
      fail("expected " + count + " items at '" + path + "' but got " + node.size());
    }
    return this;
  }

  /// A 422 whose `errors` has a message for the field (a key such as `author.name` is read
  /// whole, not as a path).
  public TestResponse assertInvalid(String field) {
    assertStatus(422);
    JsonNode messages = errors().get(field);
    if (messages == null || !messages.isArray() || messages.isEmpty()) {
      fail("expected a validation error for '" + field + "'");
    }
    return this;
  }

  /// A 422 whose `errors` has exactly this message among the field's messages.
  public TestResponse assertInvalid(String field, String message) {
    assertInvalid(field);
    for (JsonNode m : errors().get(field)) {
      if (m.isString() && m.asString().equals(message)) {
        return this;
      }
    }
    fail("expected the validation error '" + message + "' for '" + field + "'");
    return this;
  }

  /// No validation error for the field: the response is not a 422, or its `errors` does not
  /// name the field.
  public TestResponse assertValid(String field) {
    if (response.status() == 422 && errors().get(field) != null) {
      fail("expected no validation error for '" + field + "'");
    }
    return this;
  }

  private @Nullable Cookie findCookie(String name) {
    Cookie found = null;
    for (Cookie cookie : response.cookies()) {
      if (cookie.name().equals(name)) {
        found = cookie;
      }
    }
    return found;
  }

  private String decryptCookieValue(String name, String rawValue) {
    if (encrypter == null) {
      return rawValue;
    }
    String decrypted = CookieCipher.decrypt(encrypter, name, rawValue);
    return decrypted != null ? decrypted : rawValue;
  }

  private @Nullable Object readSessionPath(String key) {
    if (sessions == null) {
      fail("session assertions require SessionManager to be registered on the application");
      return null;
    }
    String cookieName = sessions.config().cookieName();
    Cookie setCookie = findCookie(cookieName);
    String raw = setCookie != null
        ? setCookie.value()
        : (jar != null ? jar.get(cookieName) : null);
    if (raw == null) {
      return null;
    }
    String sessionCookieValue = decryptCookieValue(cookieName, raw);
    Map<String, @Nullable Object> data = sessions.inspect(sessionCookieValue);
    if (data.containsKey(key)) {
      return data.get(key);
    }
    Object current = data;
    for (String part : key.split("\\.")) {
      if (current instanceof Map<?, ?> map) {
        current = map.get(part);
      } else {
        return null;
      }
    }
    return current;
  }

  private JsonNode errors() {
    JsonNode errors = json().get("errors");
    if (errors == null || !errors.isObject()) {
      fail("expected a JSON body with \"errors\"");
      throw new AssertionError("unreachable");
    }
    return errors;
  }

  private @Nullable JsonNode at(String path) {
    JsonNode node = json();
    for (String part : path.split("\\.")) {
      if (node == null) {
        return null;
      }
      node = node.isArray() && isIndex(part) ? node.get(Integer.parseInt(part)) : node.get(part);
    }
    return node;
  }

  private static boolean isIndex(String s) {
    if (s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      if (!Character.isDigit(s.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  // ---- Views -----------------------------------------------------------------------------

  /// Asserts that this response rendered the view named `expectedName`.
  public TestResponse assertViewIs(String expectedName) {
    ViewBody view = requireViewBody();
    if (!expectedName.equals(view.viewName())) {
      fail("expected view '" + expectedName + "' but got '" + view.viewName() + "'");
    }
    return this;
  }

  /// Asserts that the direct view data contains a value at dot-path `path` (e.g. `"users.0.name"`).
  public TestResponse assertViewPresent(String path) {
    JsonNode node = viewDataAt(path);
    if (node == null) {
      fail("expected view data to have '" + path + "'");
    }
    return this;
  }

  /// Asserts that the direct view data does not contain a value at dot-path `path`.
  public TestResponse assertViewMissing(String path) {
    if (viewDataAt(path) != null) {
      fail("expected view data not to have '" + path + "'");
    }
    return this;
  }

  /// Asserts that the direct view data at dot-path `path` equals `expected`.
  public TestResponse assertViewHas(String path, @Nullable Object expected) {
    JsonNode node = viewDataAt(path);
    if (node == null) {
      fail("no view data value at '" + path + "'");
      return this;
    }
    JsonNode want = Json.tree(Json.bytes(expected));
    if (!node.equals(want)) {
      fail("at view data '" + path + "': expected " + want + " but got " + node);
    }
    return this;
  }

  private ViewBody requireViewBody() {
    if (response.body() instanceof ViewBody v) {
      return v;
    }
    fail("expected a view response, but body was " + response.body().getClass().getSimpleName());
    throw new AssertionError("unreachable");
  }

  private @Nullable JsonNode viewDataAt(String path) {
    ViewBody view = requireViewBody();
    JsonNode node = Json.tree(Json.bytes(view.data()));
    for (String part : path.split("\\.")) {
      if (node == null) {
        return null;
      }
      node = node.isArray() && isIndex(part) ? node.get(Integer.parseInt(part)) : node.get(part);
    }
    return node;
  }

  private void fail(String message) {
    String body = text();
    if (body.length() > 2000) {
      body = body.substring(0, 2000) + "…";
    }
    throw new AssertionError(message + "\nresponse body: " + body);
  }
}
