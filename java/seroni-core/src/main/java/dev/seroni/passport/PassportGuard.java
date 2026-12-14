package dev.seroni.passport;

import dev.seroni.auth.RequestGuard;
import dev.seroni.http.Request;
import dev.seroni.identity.ApplicationPrincipal;
import dev.seroni.identity.CustomerPrincipal;
import dev.seroni.identity.Principal;
import dev.seroni.identity.PrincipalType;
import dev.seroni.identity.WorkforcePrincipal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Stateless [RequestGuard] for `AuthVia` that authenticates incoming `Authorization: Bearer ...`
/// headers as either a signed Passport JWS token (classical, post-quantum, or hybrid) or a
/// Sanctum-compatible Personal Access Token (`seroni_pat_...`), resolving a typed [Principal].
public final class PassportGuard implements RequestGuard<Principal> {

  private final PassportManager passport;

  public PassportGuard(PassportManager passport) {
    this.passport = passport;
  }

  @Override
  public @Nullable Principal authenticate(Request request) {
    String bearer = request.bearerToken();
    if (bearer == null || bearer.isBlank()) {
      return null;
    }
    try {
      if (bearer.startsWith(PassportManager.PAT_PREFIX)) {
        PersonalAccessTokenRecord pat = passport.verifyPersonalAccessToken(bearer);
        return toPrincipal(
            pat.subject(), pat.principalType(), pat.tenantId(), null, pat.abilities(), pat.roles());
      }
      PassportClaims claims = passport.verifyAccessToken(bearer);
      return toPrincipal(
          claims.subject(),
          claims.principalType(),
          claims.tenantId(),
          claims.clientId(),
          claims.scopes(),
          claims.roles());
    } catch (PassportException e) {
      return null;
    }
  }

  private static Principal toPrincipal(
      String subject,
      PrincipalType type,
      @Nullable String tenantId,
      @Nullable String clientId,
      Set<String> scopes,
      Set<String> roles) {
    return switch (type) {
      case CUSTOMER -> new CustomerPrincipal(subject, "", null, false, scopes, roles, null, null);
      case WORKFORCE -> new WorkforcePrincipal(
          subject, tenantId == null ? "" : tenantId, "", subject, "", null, true,
          scopes, roles, Map.of());
      case APPLICATION -> new ApplicationPrincipal(
          subject,
          clientId == null ? subject : clientId,
          tenantId,
          clientId == null ? subject : clientId,
          "",
          null,
          null,
          scopes,
          roles,
          true,
          "HMAC-SHA256",
          null,
          null,
          Instant.EPOCH);
    };
  }
}
