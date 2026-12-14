package dev.seroni.lang;

import dev.seroni.http.Handler;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.session.Session;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// HTTP middleware resolving the active locale per request (from query parameter, session, or
/// `Accept-Language` header, matched against `supported` locales) and binding
/// [Translator#CURRENT_LOCALE] via `ScopedValue`.
public final class SetLocale implements Middleware {

  private final Set<String> supported;
  private final String queryParam;
  private final String sessionKey;

  public SetLocale(List<String> supported) {
    this(supported, "lang", "locale");
  }

  public SetLocale(List<String> supported, String queryParam, String sessionKey) {
    Set<String> norm = new LinkedHashSet<>();
    for (String loc : supported) {
      norm.add(Translator.normalizeLocale(loc));
    }
    this.supported = Set.copyOf(norm);
    this.queryParam = queryParam;
    this.sessionKey = sessionKey;
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String chosen = resolve(request);
    if (chosen == null) {
      return next.handle(request);
    }
    return ScopedValue.where(Translator.CURRENT_LOCALE, chosen).call(() -> next.handle(request));
  }

  private @Nullable String resolve(Request request) {
    String fromQuery = match(request.query(queryParam));
    if (fromQuery != null) {
      if (Session.isBound()) {
        Session.current().put(sessionKey, fromQuery);
      }
      return fromQuery;
    }
    if (Session.isBound()) {
      String fromSession = match(Session.current().string(sessionKey));
      if (fromSession != null) {
        return fromSession;
      }
    }
    String accept = request.header("Accept-Language");
    if (accept != null && !accept.isBlank()) {
      for (String part : accept.split(",")) {
        int semi = part.indexOf(';');
        String tag = semi >= 0 ? part.substring(0, semi) : part;
        String matched = match(tag);
        if (matched != null) {
          return matched;
        }
      }
    }
    return null;
  }

  private @Nullable String match(@Nullable String candidate) {
    if (candidate == null || candidate.isBlank()) {
      return null;
    }
    String norm = Translator.normalizeLocale(candidate);
    if (supported.contains(norm)) {
      return norm;
    }
    int dash = norm.indexOf('-');
    if (dash > 0) {
      String base = norm.substring(0, dash);
      if (supported.contains(base)) {
        return base;
      }
    }
    return null;
  }
}
