package io.belac.larajava.http;

import io.belac.larajava.auth.Auth;
import io.belac.larajava.auth.Authenticatable;
import io.belac.larajava.json.Json;
import io.belac.larajava.routing.Urls;
import io.belac.larajava.session.Session;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.QueryBind;
import io.belac.larajava.validation.Validate;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;

/// An HTTP request. Immutable, except that the query string and cookies are parsed on first use.
///
/// The body is read in full before the handler runs, up to `HTTP_MAX_BODY`.
public final class Request {

  private static final byte[] NO_BODY = new byte[0];

  private final Method method;
  private final String path;
  private final @Nullable String rawQuery;
  private final Headers headers;
  private final byte[] body;
  private final @Nullable String remoteAddress;
  private final PathParams params;
  private final @Nullable String routeName;
  private @Nullable Map<String, List<String>> query;
  private @Nullable Map<String, String> cookies;
  private @Nullable MultipartData multipart;

  private Request(
      Method method,
      String path,
      @Nullable String rawQuery,
      Headers headers,
      byte[] body,
      @Nullable String remoteAddress,
      PathParams params,
      @Nullable String routeName,
      @Nullable Map<String, String> cookies) {
    this.method = method;
    this.path = path.isEmpty() ? "/" : path;
    this.rawQuery = rawQuery;
    this.headers = headers;
    this.body = body;
    this.remoteAddress = remoteAddress;
    this.params = params;
    this.routeName = routeName;
    this.cookies = cookies;
  }

  /// A request for a target such as `/posts?page=2`, with no headers and no body.
  public static Request of(Method method, String target) {
    return of(method, target, Headers.empty(), NO_BODY, null);
  }

  /// A request as a server adapter builds it. The body array is kept, not copied.
  public static Request of(
      Method method,
      String target,
      Headers headers,
      byte[] body,
      @Nullable String remoteAddress) {
    int q = target.indexOf('?');
    String path = q >= 0 ? target.substring(0, q) : target;
    String rawQuery = q >= 0 ? target.substring(q + 1) : null;
    return new Request(
        method, path, rawQuery, headers, body, remoteAddress, PathParams.none(), null, null);
  }

  /// A copy carrying the matched route's name and parameters.
  public Request withRoute(@Nullable String name, PathParams routeParams) {
    return new Request(
        method, path, rawQuery, headers, body, remoteAddress, routeParams, name, cookies);
  }

  /// A copy carrying the given parsed/decrypted cookie values.
  public Request withCookies(Map<String, String> newCookies) {
    Map<String, String> copy = newCookies.isEmpty()
        ? Map.of()
        : Collections.unmodifiableMap(new LinkedHashMap<>(newCookies));
    return new Request(
        method, path, rawQuery, headers, body, remoteAddress, params, routeName, copy);
  }

  public Method method() {
    return method;
  }

  /// The path, without the query string and still percent-encoded.
  public String path() {
    return path;
  }

  public @Nullable String rawQuery() {
    return rawQuery;
  }

  public Headers headers() {
    return headers;
  }

  public @Nullable String header(String name) {
    return headers.first(name);
  }

  /// A cookie sent by the client (decrypted automatically when `EncryptCookies` runs), or `null`.
  public @Nullable String cookie(String name) {
    return cookies().get(name);
  }

  /// Every cookie sent by the client.
  public Map<String, String> cookies() {
    Map<String, String> c = cookies;
    if (c == null) {
      c = CookieCodec.parseRequestCookies(headers);
      cookies = c;
    }
    return c;
  }

  /// Whether a session is active for this request (`StartSession` ran).
  public boolean hasSession() {
    return Session.isBound();
  }

  /// The active session; fails on stateless routes that do not run `StartSession`.
  public Session session() {
    return Session.current();
  }

  /// The logged-in user cast to `type`, or `null` for a guest.
  public <U extends Authenticatable> @Nullable U user(Class<U> type) {
    return Auth.user(type);
  }

  /// The token from `Authorization: Bearer <token>`, or `null` when absent.
  public @Nullable String bearerToken() {
    String auth = header("Authorization");
    if (auth == null || auth.length() <= 7) {
      return null;
    }
    if (!auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return null;
    }
    String token = auth.substring(7).strip();
    return token.isEmpty() ? null : token;
  }

  /// The full URL of this request (`scheme://host/path?query`).
  public String fullUrl() {
    return Urls.fullUrl(this);
  }

  /// Whether this request carries a valid, non-expired URL signature.
  public boolean hasValidSignature() {
    return Urls.hasValidSignature(this);
  }

  /// The peer's address; never taken from a header.
  public @Nullable String remoteAddress() {
    return remoteAddress;
  }

  /// The name of the matched route, or null before routing or for an unnamed route.
  public @Nullable String routeName() {
    return routeName;
  }

  /// A route parameter, decoded. Fails when the route has no parameter of that name, which is a
  /// mistake in the code, not in the request.
  public String param(String name) {
    String v = params.get(name);
    if (v == null) {
      throw new IllegalStateException("the route has no parameter {" + name + "}");
    }
    return v;
  }

  /// A route parameter as a long. A value that is not a number answers 404, as a missing record
  /// would.
  public long paramLong(String name) {
    try {
      return Long.parseLong(param(name));
    } catch (NumberFormatException e) {
      throw HttpException.notFound();
    }
  }

  /// Every route parameter.
  public PathParams params() {
    return params;
  }

  /// The first value of a query parameter, or null.
  public @Nullable String query(String name) {
    List<String> values = queryMap().get(name);
    return values == null || values.isEmpty() ? null : values.getFirst();
  }

  /// Every value of a query parameter.
  public List<String> queryAll(String name) {
    List<String> values = queryMap().get(name);
    return values == null ? List.of() : values;
  }

  /// The parsed query string.
  public Map<String, List<String>> queryMap() {
    Map<String, List<String>> q = query;
    if (q == null) {
      q = UrlCodec.parseQuery(rawQuery);
      query = q;
    }
    return q;
  }

  /// The raw body. Shared, not copied: do not change it.
  public byte[] body() {
    return body;
  }

  /// The body as UTF-8 text.
  public String text() {
    return new String(body, StandardCharsets.UTF_8);
  }

  /// The body read as JSON into a type. A body that does not fit answers 400.
  public <T> T json(Class<T> type) {
    if (body.length == 0) {
      throw HttpException.badRequest("A JSON body is required.");
    }
    try {
      return Json.read(body, type);
    } catch (JacksonException e) {
      throw HttpException.badRequest("The JSON body is malformed.");
    }
  }

  /// This request's input validated into an `@Input` record: see [Validate] for the steps.
  /// Throws a 422 `ValidationException` when it is invalid and a 403 when not authorized.
  public <T extends Record & FormRequest> T validate(Class<T> type) {
    return Validate.input(this, type);
  }

  /// This request's query string bound leniently into a `@QueryInput` record: nullable and
  /// `@Default` components silently fall back when missing or invalid, while required components
  /// answer 400.
  public <T extends Record> T queryInput(Class<T> type) {
    return QueryBind.from(this, type);
  }

  /// Whether the body is declared as `multipart/form-data`.
  public boolean isMultipart() {
    return MultipartParser.isMultipart(header("Content-Type"));
  }

  /// First uploaded file for `name`, or `null` when absent.
  public @Nullable UploadedFile file(String name) {
    List<UploadedFile> list = multipart().files().get(name);
    return list == null || list.isEmpty() ? null : list.getFirst();
  }

  /// All uploaded files for `name` (empty list when none).
  public List<UploadedFile> files(String name) {
    List<UploadedFile> list = multipart().files().get(name);
    return list == null ? List.of() : list;
  }

  /// Every uploaded file grouped by form field name.
  public Map<String, List<UploadedFile>> allFiles() {
    return multipart().files();
  }

  /// Whether at least one uploaded file was sent under `name`.
  public boolean hasFile(String name) {
    return file(name) != null;
  }

  /// Text form fields parsed from a `multipart/form-data` request (empty for non-multipart requests).
  public Map<String, List<String>> multipartFields() {
    return multipart().fields();
  }

  private MultipartData multipart() {
    MultipartData m = multipart;
    if (m == null) {
      m = MultipartParser.parse(header("Content-Type"), body);
      multipart = m;
    }
    return m;
  }

  /// Whether the body is declared as JSON.
  public boolean isJson() {
    String type = header("Content-Type");
    return type != null && isJsonType(type);
  }

  /// Whether the client wants JSON back: an `Accept` header naming JSON, an XHR request that
  /// accepts anything, or a path under `/api`. As in Laravel, an XHR request that asks for HTML,
  /// which is what an Inertia visit sends, does not want JSON.
  public boolean wantsJson() {
    String accept = header("Accept");
    if (accept != null && isJsonType(accept)) {
      return true;
    }
    if ("XMLHttpRequest".equalsIgnoreCase(header("X-Requested-With"))
        && (accept == null || accept.isEmpty() || accept.contains("*/*"))) {
      return true;
    }
    return path.equals("/api") || path.startsWith("/api/");
  }

  private static boolean isJsonType(String value) {
    String v = value.toLowerCase(Locale.ROOT);
    return v.contains("/json") || v.contains("+json");
  }

  @Override
  public String toString() {
    return method + " " + path + (rawQuery == null ? "" : "?" + rawQuery);
  }
}
