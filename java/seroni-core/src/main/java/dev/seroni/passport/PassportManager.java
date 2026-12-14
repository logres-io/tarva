package dev.seroni.passport;

import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.crypto.pq.SigningKeyRing;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.http.UrlCodec;
import dev.seroni.json.Json;
import dev.seroni.identity.ApplicationIdentityService;
import dev.seroni.identity.ApplicationPrincipal;
import dev.seroni.identity.Principal;
import dev.seroni.routing.Router;
import dev.seroni.support.Str;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/// OAuth2 authorization server and Personal Access Token manager supporting classical (`Ed25519`),
/// post-quantum (`ML-DSA-44`/`65`/`87`), and hybrid (`Ed25519+ML-DSA-65`) signed tokens.
///
/// Supports `client_credentials` (for first-class [ApplicationPrincipal]s), `authorization_code`
/// with mandatory PKCE S256, rotating `refresh_token` with reuse detection, and Sanctum-compatible
/// Personal Access Tokens.
public final class PassportManager {

  public static final ServiceKey<PassportManager> KEY = ServiceKey.create("passport");
  public static final String PAT_PREFIX = "seroni_pat_";

  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();

  private final String issuer;
  private final AtomicReference<SigningKeyRing> keyRing;
  private final PassportStore store;
  private final @Nullable ApplicationIdentityService applicationIdentities;
  private final InstantSource clock;
  private final Duration accessTokenTtl;
  private final Duration refreshTokenTtl;
  private final Duration authCodeTtl;

  public PassportManager(
      String issuer,
      SigningKeyRing keyRing,
      PassportStore store,
      @Nullable ApplicationIdentityService applicationIdentities,
      InstantSource clock,
      Duration accessTokenTtl,
      Duration refreshTokenTtl) {
    this.issuer = issuer;
    this.keyRing = new AtomicReference<>(keyRing);
    this.store = store;
    this.applicationIdentities = applicationIdentities;
    this.clock = clock;
    this.accessTokenTtl = accessTokenTtl;
    this.refreshTokenTtl = refreshTokenTtl;
    this.authCodeTtl = Duration.ofMinutes(5);
  }

  public String issuer() {
    return issuer;
  }

  public SigningKeyRing keyRing() {
    return keyRing.get();
  }

  /// Rotates to `next` as the active signing key while keeping previous keys available in JWKS
  /// for verifying existing tokens.
  public SigningKeyRing rotateSigningKey(SigningKeyPair next) {
    return keyRing.updateAndGet(ring -> ring.rotate(next));
  }

  /// Issues a signed access token for an [ApplicationPrincipal] via OAuth2 `client_credentials`.
  public IssuedToken issueClientCredentialsToken(
      String clientId, String clientSecret, Set<String> requestedScopes) {
    if (applicationIdentities == null) {
      throw new PassportException(500, "ApplicationIdentityService is not configured");
    }
    ApplicationPrincipal app = applicationIdentities.authenticate(clientId, clientSecret);
    if (app == null) {
      throw new PassportException(401, "invalid client credentials");
    }
    Set<String> granted = intersectScopes(app.scopes(), requestedScopes);
    return mintAccessToken(
        app.principalId(), app.principalType(), app.tenantId(), app.clientId(),
        granted, app.roles(), null);
  }

  /// Creates a single-use OAuth2 authorization code bound to a PKCE S256 challenge.
  public String createAuthorizationCode(
      String clientId,
      String redirectUri,
      Principal principal,
      Set<String> scopes,
      String codeChallengeS256) {
    if (codeChallengeS256.isBlank()) {
      throw new PassportException(400, "PKCE code_challenge (S256) is required");
    }
    String rawCode = ApplicationIdentityService.randomToken(32);
    Set<String> granted = intersectScopes(principal.scopes(), scopes);
    store.saveAuthCode(new AuthCodeRecord(
        ApplicationIdentityService.sha256Hex(rawCode),
        clientId,
        redirectUri,
        principal.principalId(),
        principal.principalType(),
        principal.tenantId(),
        granted,
        principal.roles(),
        codeChallengeS256,
        clock.instant().plus(authCodeTtl),
        false));
    return rawCode;
  }

  /// Exchanges a single-use authorization code + PKCE `code_verifier` for a signed access token
  /// and a rotating refresh token.
  public IssuedToken exchangeAuthorizationCode(
      String clientId, String redirectUri, String code, String codeVerifier) {
    AuthCodeRecord rec = store.consumeAuthCode(ApplicationIdentityService.sha256Hex(code));
    if (rec == null || rec.consumed() || !rec.expiresAt().isAfter(clock.instant())) {
      throw new PassportException(400, "invalid or expired authorization code");
    }
    if (!rec.clientId().equals(clientId) || !rec.redirectUri().equals(redirectUri)) {
      throw new PassportException(400, "authorization code client or redirect_uri mismatch");
    }
    String computedChallenge = pkceS256(codeVerifier);
    if (!ApplicationIdentityService.constantTimeEquals(rec.codeChallengeS256(), computedChallenge)) {
      throw new PassportException(400, "invalid PKCE code_verifier");
    }
    String familyId = Str.ulid(clock);
    String plainRefresh = issueRefreshToken(
        familyId, rec.clientId(), rec.subject(), rec.principalType(), rec.tenantId(),
        rec.scopes(), rec.roles());
    return mintAccessToken(
        rec.subject(), rec.principalType(), rec.tenantId(), rec.clientId(),
        rec.scopes(), rec.roles(), plainRefresh);
  }

  /// Rotates a refresh token and mints a fresh access token. Replaying an already-used refresh
  /// token immediately revokes the entire token family.
  public IssuedToken refresh(String plainRefreshToken) {
    String hash = ApplicationIdentityService.sha256Hex(plainRefreshToken);
    RefreshTokenRecord existing = store.findRefreshToken(hash);
    if (existing == null || existing.revoked()) {
      throw new PassportException(401, "invalid or revoked refresh token");
    }
    if (existing.used()) {
      // Replay detected: revoke the entire refresh token family immediately.
      store.revokeRefreshTokenFamily(existing.familyId());
      throw new PassportException(401, "refresh token reuse detected; token family revoked");
    }
    if (!existing.expiresAt().isAfter(clock.instant())) {
      throw new PassportException(401, "refresh token has expired");
    }
    store.markRefreshTokenUsed(hash);
    String nextRefresh = issueRefreshToken(
        existing.familyId(), existing.clientId(), existing.subject(), existing.principalType(),
        existing.tenantId(), existing.scopes(), existing.roles());
    return mintAccessToken(
        existing.subject(), existing.principalType(), existing.tenantId(), existing.clientId(),
        existing.scopes(), existing.roles(), nextRefresh);
  }

  /// Verifies a signed Passport access token (checking signature, algorithm pinning, issuer,
  /// expiry, and JTI revocation).
  public PassportClaims verifyAccessToken(String bearerToken) {
    PassportClaims claims = PassportTokenCodec.verify(keyRing.get(), issuer, bearerToken, clock);
    if (store.isAccessTokenRevoked(claims.jti())) {
      throw new PassportException(401, "access token has been revoked");
    }
    return claims;
  }

  /// Revokes a signed access token by its `jti` until its natural expiry.
  public void revokeAccessToken(PassportClaims claims) {
    store.revokeAccessTokenJti(claims.jti(), claims.expiresAt());
  }

  /// Issues a Sanctum-compatible Personal Access Token (`seroni_pat_<id>_<secret>`).
  public IssuedPersonalAccessToken createPersonalAccessToken(
      Principal principal, String name, Set<String> abilities, @Nullable Duration ttl) {
    String id = Str.ulid(clock);
    String secret = ApplicationIdentityService.randomToken(32);
    Instant now = clock.instant();
    Instant exp = ttl == null ? null : now.plus(ttl);
    PersonalAccessTokenRecord record = new PersonalAccessTokenRecord(
        id,
        name,
        ApplicationIdentityService.sha256Hex(secret),
        principal.principalId(),
        principal.principalType(),
        principal.tenantId(),
        abilities,
        principal.roles(),
        exp,
        null,
        now);
    store.savePersonalAccessToken(record);
    return new IssuedPersonalAccessToken(record, PAT_PREFIX + id + "_" + secret);
  }

  /// Verifies a Personal Access Token in constant time and updates `lastUsedAt`.
  public PersonalAccessTokenRecord verifyPersonalAccessToken(String plainToken) {
    if (!plainToken.startsWith(PAT_PREFIX)) {
      throw new PassportException(401, "invalid personal access token");
    }
    String rest = plainToken.substring(PAT_PREFIX.length());
    int sep = rest.indexOf('_');
    if (sep <= 0 || sep == rest.length() - 1) {
      throw new PassportException(401, "malformed personal access token");
    }
    String id = rest.substring(0, sep);
    String secret = rest.substring(sep + 1);
    PersonalAccessTokenRecord rec = store.findPersonalAccessToken(id);
    if (rec == null) {
      throw new PassportException(401, "invalid or revoked personal access token");
    }
    if (rec.expiresAt() != null && !rec.expiresAt().isAfter(clock.instant())) {
      throw new PassportException(401, "personal access token has expired");
    }
    if (!ApplicationIdentityService.constantTimeEquals(
        rec.tokenHash(), ApplicationIdentityService.sha256Hex(secret))) {
      throw new PassportException(401, "invalid personal access token");
    }
    store.touchPersonalAccessToken(id, clock.instant());
    return rec;
  }

  public void revokePersonalAccessToken(String id) {
    store.revokePersonalAccessToken(id);
  }

  /// Registers standard JWKS (`GET /.well-known/jwks.json`) and OAuth2 token endpoint
  /// (`POST /oauth/token`).
  public void routes(Router router) {
    router.get("/.well-known/jwks.json", req -> Response.json(keyRing.get().toJwks()));
    router.post("/oauth/token", this::handleTokenEndpoint);
  }

  private Response handleTokenEndpoint(Request req) {
    Map<String, String> form = parseTokenRequest(req);
    String grantType = form.getOrDefault("grant_type", "");
    IssuedToken issued = switch (grantType) {
      case "client_credentials" -> issueClientCredentialsToken(
          form.getOrDefault("client_id", ""),
          form.getOrDefault("client_secret", ""),
          parseScopes(form.get("scope")));
      case "authorization_code" -> exchangeAuthorizationCode(
          form.getOrDefault("client_id", ""),
          form.getOrDefault("redirect_uri", ""),
          form.getOrDefault("code", ""),
          form.getOrDefault("code_verifier", ""));
      case "refresh_token" -> refresh(form.getOrDefault("refresh_token", ""));
      default -> throw new PassportException(400, "unsupported grant_type: " + grantType);
    };
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("token_type", issued.tokenType());
    body.put("access_token", issued.accessToken());
    body.put("expires_in", issued.expiresIn());
    if (issued.refreshToken() != null) {
      body.put("refresh_token", issued.refreshToken());
    }
    body.put("scope", String.join(" ", issued.scopes()));
    body.put("alg", issued.algorithm());
    return Response.json(body).withHeader("Cache-Control", "no-store");
  }

  private static Map<String, String> parseTokenRequest(Request req) {
    Map<String, String> form = new LinkedHashMap<>();
    if (req.isJson() && req.body().length > 0) {
      tools.jackson.databind.JsonNode root = Json.tree(req.body());
      for (Map.Entry<String, tools.jackson.databind.JsonNode> entry : root.properties()) {
        if (!entry.getValue().isNull()) {
          form.put(entry.getKey(), entry.getValue().asString(""));
        }
      }
    } else {
      Map<String, List<String>> parsed = UrlCodec.parseQuery(req.text());
      for (Map.Entry<String, List<String>> entry : parsed.entrySet()) {
        if (!entry.getValue().isEmpty()) {
          form.put(entry.getKey(), entry.getValue().getFirst());
        }
      }
    }
    return form;
  }

  private IssuedToken mintAccessToken(
      String subject,
      dev.seroni.identity.PrincipalType principalType,
      @Nullable String tenantId,
      @Nullable String clientId,
      Set<String> scopes,
      Set<String> roles,
      @Nullable String refreshToken) {
    SigningKeyPair key = keyRing.get().active();
    Instant now = clock.instant();
    Instant exp = now.plus(accessTokenTtl);
    PassportClaims claims = new PassportClaims(
        Str.ulid(clock),
        issuer,
        subject,
        principalType,
        tenantId,
        clientId,
        List.of(issuer),
        scopes,
        roles,
        now,
        exp,
        Map.of());
    String jwt = PassportTokenCodec.sign(key, claims);
    return new IssuedToken(
        "Bearer", jwt, accessTokenTtl.toSeconds(), refreshToken, scopes, key.algorithm().id());
  }

  private String issueRefreshToken(
      String familyId,
      String clientId,
      String subject,
      dev.seroni.identity.PrincipalType principalType,
      @Nullable String tenantId,
      Set<String> scopes,
      Set<String> roles) {
    String raw = "seroni_rt_" + ApplicationIdentityService.randomToken(32);
    store.saveRefreshToken(new RefreshTokenRecord(
        ApplicationIdentityService.sha256Hex(raw),
        familyId,
        clientId,
        subject,
        principalType,
        tenantId,
        scopes,
        roles,
        clock.instant().plus(refreshTokenTtl),
        false,
        false));
    return raw;
  }

  private static Set<String> intersectScopes(Set<String> allowed, Set<String> requested) {
    if (requested.isEmpty()) {
      return allowed;
    }
    if (allowed.contains("*")) {
      return requested;
    }
    Set<String> out = new LinkedHashSet<>();
    for (String s : requested) {
      if (allowed.contains(s)) {
        out.add(s);
      }
    }
    return out;
  }

  private static Set<String> parseScopes(@Nullable String scopeParam) {
    if (scopeParam == null || scopeParam.isBlank()) {
      return Set.of();
    }
    Set<String> out = new LinkedHashSet<>();
    for (String part : scopeParam.strip().split("\\s+")) {
      if (!part.isEmpty()) {
        out.add(part);
      }
    }
    return out;
  }

  public static String pkceS256(String verifier) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return B64_URL.encodeToString(md.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
