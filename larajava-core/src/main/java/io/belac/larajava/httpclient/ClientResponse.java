package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Headers;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;

/// An outbound HTTP response with status helpers, JSON decoding, and [#ensureSuccessful()].
@ValueBased
public record ClientResponse(int status, Headers headers, byte[] body, String url) {

  public boolean successful() {
    return status >= 200 && status < 300;
  }

  public boolean redirect() {
    return status >= 300 && status < 400;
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

  public @Nullable String header(String name) {
    return headers.first(name);
  }

  public List<String> headers(String name) {
    return headers.all(name);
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

  /// Returns this response if 2xx, or throws [HttpStatusException].
  public ClientResponse ensureSuccessful() {
    if (!successful()) {
      throw new HttpStatusException(this);
    }
    return this;
  }
}
