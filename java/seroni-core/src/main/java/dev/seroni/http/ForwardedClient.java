package dev.seroni.http;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// Resolved client metadata derived by [TrustProxies] from `X-Forwarded-*` headers when the
/// immediate peer is a trusted reverse proxy.
@ValueBased
public record ForwardedClient(
    String clientIp,
    String scheme,
    @Nullable String host,
    @Nullable Integer port) {

  public boolean isSecure() {
    return "https".equalsIgnoreCase(scheme);
  }
}
