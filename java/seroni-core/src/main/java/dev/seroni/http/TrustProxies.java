package dev.seroni.http;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Resolves real client IP, scheme, host, and port from `X-Forwarded-*` headers ONLY when
/// `request.remoteAddress()` matches a configured trusted proxy (preventing IP/HTTPS spoofing).
public final class TrustProxies implements Middleware {

  private static final ScopedValue<ForwardedClient> CURRENT = ScopedValue.newInstance();

  private final Set<String> trusted;
  private final boolean trustAll;

  private TrustProxies(Set<String> trusted, boolean trustAll) {
    this.trusted = Set.copyOf(trusted);
    this.trustAll = trustAll;
  }

  public static TrustProxies all() {
    return new TrustProxies(Set.of(), true);
  }

  public static TrustProxies of(String... proxyIps) {
    return new TrustProxies(Set.of(proxyIps), false);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String remote = request.remoteAddress() == null ? "127.0.0.1" : request.remoteAddress();
    if (!trustAll && !trusted.contains(remote)) {
      return next.handle(request);
    }
    String clientIp = firstForwarded(request.header("X-Forwarded-For"), remote);
    String scheme = firstForwarded(request.header("X-Forwarded-Proto"), "http");
    String host = firstForwarded(request.header("X-Forwarded-Host"), request.header("Host"));
    Integer port = parsePort(firstForwarded(request.header("X-Forwarded-Port"), null));
    ForwardedClient resolved = new ForwardedClient(clientIp, scheme, host, port);
    return ScopedValue.where(CURRENT, resolved).call(() -> next.handle(request));
  }

  public static String clientIp(Request request) {
    if (CURRENT.isBound()) {
      return CURRENT.get().clientIp();
    }
    return request.remoteAddress() == null ? "127.0.0.1" : request.remoteAddress();
  }

  public static String scheme(Request request) {
    return CURRENT.isBound() ? CURRENT.get().scheme() : "http";
  }

  public static boolean isSecure(Request request) {
    return CURRENT.isBound() && CURRENT.get().isSecure();
  }

  public static @Nullable String host(Request request) {
    return CURRENT.isBound() ? CURRENT.get().host() : request.header("Host");
  }

  private static String firstForwarded(@Nullable String header, @Nullable String fallback) {
    if (header == null || header.isBlank()) {
      return fallback == null ? "" : fallback;
    }
    int comma = header.indexOf(',');
    String first = comma >= 0 ? header.substring(0, comma) : header;
    String trimmed = first.strip();
    return trimmed.isEmpty() ? (fallback == null ? "" : fallback) : trimmed;
  }

  private static @Nullable Integer parsePort(@Nullable String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Integer.parseInt(raw.strip());
    } catch (NumberFormatException e) {
      return null;
    }
  }
}
