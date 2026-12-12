package io.belac.larajava.testing;

import io.belac.larajava.http.Cookie;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Per-browser cookie jar shared across requests on one [TestClient] (isolated per
/// [TestClient#newBrowser()]).
final class TestCookieJar {

  private final Map<String, String> cookies = new LinkedHashMap<>();

  synchronized void put(String name, String rawValue) {
    cookies.put(name, rawValue);
  }

  synchronized void remove(String name) {
    cookies.remove(name);
  }

  synchronized @Nullable String get(String name) {
    return cookies.get(name);
  }

  synchronized void absorb(List<Cookie> responseCookies) {
    for (Cookie cookie : responseCookies) {
      if (cookie.isExpired()) {
        cookies.remove(cookie.name());
      } else {
        cookies.put(cookie.name(), cookie.value());
      }
    }
  }

  synchronized @Nullable String toCookieHeader() {
    if (cookies.isEmpty()) {
      return null;
    }
    StringBuilder sb = new StringBuilder(cookies.size() * 32);
    boolean first = true;
    for (Map.Entry<String, String> entry : cookies.entrySet()) {
      if (!first) {
        sb.append("; ");
      }
      sb.append(entry.getKey()).append('=').append(entry.getValue());
      first = false;
    }
    return sb.toString();
  }
}
