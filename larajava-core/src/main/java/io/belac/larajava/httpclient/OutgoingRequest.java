package io.belac.larajava.httpclient;

import io.belac.larajava.http.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Mutable view of a request passed to `beforeSending` hooks right before each attempt is sent.
public final class OutgoingRequest {

  private final Method method;
  private final String url;
  private final Map<String, String> headers;
  private final byte[] body;

  OutgoingRequest(Method method, String url, Map<String, String> headers, byte[] body) {
    this.method = method;
    this.url = url;
    this.headers = new LinkedHashMap<>(headers);
    this.body = body;
  }

  public Method method() {
    return method;
  }

  public String url() {
    return url;
  }

  public Map<String, String> headers() {
    return headers;
  }

  public @Nullable String header(String name) {
    for (Map.Entry<String, String> e : headers.entrySet()) {
      if (e.getKey().equalsIgnoreCase(name)) {
        return e.getValue();
      }
    }
    return null;
  }

  public void setHeader(String name, String value) {
    headers.entrySet().removeIf(e -> e.getKey().equalsIgnoreCase(name));
    headers.put(name, value);
  }

  public byte[] body() {
    return body;
  }
}
