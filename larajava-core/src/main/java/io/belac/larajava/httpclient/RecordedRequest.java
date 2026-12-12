package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.Method;
import io.belac.larajava.json.Json;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A recorded outbound request captured by [HttpFake] for assertions and dynamic callbacks.
@ValueBased
public record RecordedRequest(
    Method method,
    String url,
    Map<String, String> headers,
    byte[] body,
    Map<String, String> files) {

  public RecordedRequest {
    headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    files = Collections.unmodifiableMap(new LinkedHashMap<>(files));
  }

  public @Nullable String header(String name) {
    for (Map.Entry<String, String> e : headers.entrySet()) {
      if (e.getKey().equalsIgnoreCase(name)) {
        return e.getValue();
      }
    }
    return null;
  }

  public boolean hasHeader(String name, String value) {
    String actual = header(name);
    return value.equals(actual);
  }

  public String text() {
    return new String(body, StandardCharsets.UTF_8);
  }

  public <T> T json(Class<T> type) {
    return Json.read(body, type);
  }

  /// Decodes a JSON object or form-encoded body into a map for quick test assertions.
  @SuppressWarnings("unchecked")
  public Map<String, @Nullable Object> data() {
    if (body.length == 0) {
      return Map.of();
    }
    String contentType = header("Content-Type");
    if (contentType != null && contentType.contains("application/x-www-form-urlencoded")) {
      Map<String, @Nullable Object> map = new LinkedHashMap<>();
      for (String pair : text().split("&")) {
        int eq = pair.indexOf('=');
        if (eq > 0) {
          String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
          String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
          map.put(k, v);
        }
      }
      return Collections.unmodifiableMap(map);
    }
    return Json.read(body, Map.class);
  }

  /// Whether a file with `filename` was attached under `field`.
  public boolean hasFile(String field, String filename) {
    return filename.equals(files.get(field));
  }
}
