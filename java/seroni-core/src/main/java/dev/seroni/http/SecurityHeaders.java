package dev.seroni.http;

import org.jspecify.annotations.Nullable;

/// Middleware attaching standard HTTP security response headers (`X-Content-Type-Options`,
/// `X-Frame-Options`, `Referrer-Policy`, optional HSTS and Content-Security-Policy).
public final class SecurityHeaders implements Middleware {

  private final String frameOptions;
  private final String referrerPolicy;
  private final @Nullable String hsts;
  private final @Nullable String csp;

  private SecurityHeaders(
      String frameOptions,
      String referrerPolicy,
      @Nullable String hsts,
      @Nullable String csp) {
    this.frameOptions = frameOptions;
    this.referrerPolicy = referrerPolicy;
    this.hsts = hsts;
    this.csp = csp;
  }

  public static SecurityHeaders defaults() {
    return new SecurityHeaders("SAMEORIGIN", "strict-origin-when-cross-origin", null, null);
  }

  public SecurityHeaders withFrameOptions(String value) {
    return new SecurityHeaders(value, referrerPolicy, hsts, csp);
  }

  public SecurityHeaders withHsts(long maxAgeSeconds, boolean includeSubDomains) {
    String val = "max-age=" + maxAgeSeconds + (includeSubDomains ? "; includeSubDomains" : "");
    return new SecurityHeaders(frameOptions, referrerPolicy, val, csp);
  }

  public SecurityHeaders withContentSecurityPolicy(String policy) {
    return new SecurityHeaders(frameOptions, referrerPolicy, hsts, policy);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Response response = next.handle(request)
        .withHeader("X-Content-Type-Options", "nosniff")
        .withHeader("X-Frame-Options", frameOptions)
        .withHeader("Referrer-Policy", referrerPolicy);
    if (hsts != null) {
      response = response.withHeader("Strict-Transport-Security", hsts);
    }
    if (csp != null) {
      response = response.withHeader("Content-Security-Policy", csp);
    }
    return response;
  }
}
