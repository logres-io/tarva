package dev.tarva.httpclient;

import dev.tarva.ValueBased;
import dev.tarva.http.Cookie;
import dev.tarva.http.CookieCodec;
import dev.tarva.http.Headers;
import dev.tarva.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.type.CollectionType;
import tools.jackson.databind.type.MapType;

/// An outbound HTTP response with status helpers, JSON decoding, cookie parsing, and
/// [#ensureSuccessful()].
@ValueBased
public record ClientResponse(int status, Headers headers, byte[] body, String url) {

  public boolean successful() {
    return status >= 200 && status < 300;
  }

  public boolean ok() {
    return status == 200;
  }

  public boolean created() {
    return status == 201;
  }

  public boolean accepted() {
    return status == 202;
  }

  public boolean noContent() {
    return status == 204;
  }

  public boolean redirect() {
    return status >= 300 && status < 400;
  }

  public boolean movedPermanently() {
    return status == 301;
  }

  public boolean found() {
    return status == 302;
  }

  public boolean failed() {
    return status >= 400;
  }

  public boolean clientError() {
    return status >= 400 && status < 500;
  }

  public boolean serverError() {
    return status >= 500 && status < 600;
  }

  public boolean badRequest() {
    return status == 400;
  }

  public boolean unauthorized() {
    return status == 401;
  }

  public boolean paymentRequired() {
    return status == 402;
  }

  public boolean forbidden() {
    return status == 403;
  }

  public boolean notFound() {
    return status == 404;
  }

  public boolean requestTimeout() {
    return status == 408;
  }

  public boolean conflict() {
    return status == 409;
  }

  public boolean unprocessableEntity() {
    return status == 422;
  }

  public boolean tooManyRequests() {
    return status == 429;
  }

  public @Nullable String header(String name) {
    return headers.first(name);
  }

  public List<String> headers(String name) {
    return headers.all(name);
  }

  /// Parses all `Set-Cookie` response headers into an unmodifiable cookie name-to-value map.
  public Map<String, String> cookies() {
    List<String> raw = headers.all("Set-Cookie");
    if (raw.isEmpty()) {
      return Map.of();
    }
    Map<String, String> parsed = new LinkedHashMap<>(raw.size());
    for (String header : raw) {
      Cookie cookie = CookieCodec.parseSetCookie(header);
      if (cookie != null) {
        parsed.put(cookie.name(), cookie.value());
      }
    }
    return parsed.isEmpty() ? Map.of() : Collections.unmodifiableMap(parsed);
  }

  public String text() {
    return new String(body, StandardCharsets.UTF_8);
  }

  /// Decodes the response body as JSON into `type`, throwing [HttpDecodeException] on failure.
  public <T> T json(Class<T> type) {
    try {
      return Json.read(body, type);
    } catch (JacksonException e) {
      throw new HttpDecodeException("failed to decode JSON response from " + url, e);
    }
  }

  /// Decodes a JSON array response body into a [List] of `elementType`.
  public <T> List<T> jsonList(Class<T> elementType) {
    try {
      CollectionType listType = Json.mapper()
          .getTypeFactory()
          .constructCollectionType(List.class, elementType);
      List<T> items = Json.mapper().readValue(body, listType);
      return Collections.unmodifiableList(items);
    } catch (JacksonException e) {
      throw new HttpDecodeException("failed to decode JSON list response from " + url, e);
    }
  }

  /// Decodes a JSON object response body into a string-keyed map.
  public Map<String, @Nullable Object> jsonMap() {
    try {
      MapType mapType = Json.mapper()
          .getTypeFactory()
          .constructMapType(LinkedHashMap.class, String.class, Object.class);
      Map<String, @Nullable Object> map = Json.mapper().readValue(body, mapType);
      return Collections.unmodifiableMap(map);
    } catch (JacksonException e) {
      throw new HttpDecodeException("failed to decode JSON map response from " + url, e);
    }
  }

  /// Returns this response if 2xx, or throws [HttpStatusException].
  public ClientResponse ensureSuccessful() {
    if (!successful()) {
      throw new HttpStatusException(this);
    }
    return this;
  }

  /// Throws [HttpStatusException] if this response failed (4xx/5xx) and `condition` is true.
  public ClientResponse throwIf(boolean condition) {
    if (condition && failed()) {
      throw new HttpStatusException(this);
    }
    return this;
  }

  /// Throws [HttpStatusException] if this response failed (4xx/5xx) and `condition` matches.
  public ClientResponse throwIf(Predicate<ClientResponse> condition) {
    if (failed() && condition.test(this)) {
      throw new HttpStatusException(this);
    }
    return this;
  }

  /// Throws [HttpStatusException] if this response failed (4xx/5xx) and `condition` is false.
  public ClientResponse throwUnless(boolean condition) {
    return throwIf(!condition);
  }

  /// Throws [HttpStatusException] if this response failed (4xx/5xx) and `condition` does not match.
  public ClientResponse throwUnless(Predicate<ClientResponse> condition) {
    if (failed() && !condition.test(this)) {
      throw new HttpStatusException(this);
    }
    return this;
  }

  /// Runs `callback` when this response failed (4xx/5xx), returning `this` for chaining.
  public ClientResponse onError(Consumer<ClientResponse> callback) {
    if (failed()) {
      callback.accept(this);
    }
    return this;
  }
}
