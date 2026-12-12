package io.belac.larajava.cookie;

import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Encrypts outgoing cookies and decrypts incoming cookies on routes in the `web` group.
///
/// Each encrypted value is bound to its cookie name, so swapping two cookies fails decryption.
/// Tampered or unreadable incoming cookies are silently discarded (`request.cookie(name)` returns
/// `null`).
public final class EncryptCookies implements Middleware {

  private final Set<String> except;

  private EncryptCookies(Set<String> except) {
    this.except = except;
  }

  /// Encrypts every cookie.
  public static EncryptCookies defaults() {
    return new EncryptCookies(Set.of());
  }

  /// Encrypts every cookie except the named ones (for example a theme cookie read by scripts).
  public static EncryptCookies except(String... cookieNames) {
    return new EncryptCookies(Set.of(cookieNames));
  }

  public boolean isDisabled(String cookieName) {
    return except.contains(cookieName);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Encrypter encrypter = Encrypter.KEY.get();
    Request inbound = decryptRequest(request, encrypter);
    Current.updateRequest(inbound);
    Response response = next.handle(inbound);
    return encryptResponse(response, encrypter);
  }

  private Request decryptRequest(Request request, Encrypter encrypter) {
    Map<String, String> incoming = request.cookies();
    if (incoming.isEmpty()) {
      return request;
    }
    Map<String, String> decrypted = new LinkedHashMap<>(incoming.size());
    for (Map.Entry<String, String> entry : incoming.entrySet()) {
      String name = entry.getKey();
      String raw = entry.getValue();
      if (isDisabled(name)) {
        decrypted.put(name, raw);
      } else {
        String plain = CookieCipher.decrypt(encrypter, name, raw);
        if (plain != null) {
          decrypted.put(name, plain);
        }
      }
    }
    return request.withCookies(decrypted);
  }

  private Response encryptResponse(Response response, Encrypter encrypter) {
    List<Cookie> cookies = response.cookies();
    if (cookies.isEmpty()) {
      return response;
    }
    Response out = response;
    for (Cookie cookie : cookies) {
      if (cookie.isExpired() || isDisabled(cookie.name())) {
        continue;
      }
      out = out.withCookie(cookie.withValue(CookieCipher.encrypt(encrypter, cookie.name(), cookie.value())));
    }
    return out;
  }
}
