package dev.tarva.oidc;

import dev.tarva.foundation.Current;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.httpclient.Http;
import dev.tarva.httpclient.ClientResponse;
import dev.tarva.identity.ApplicationIdentityService;
import dev.tarva.json.Json;
import dev.tarva.passport.PassportManager;
import dev.tarva.session.Session;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/// Enterprise OpenID Connect Relying Party manager (Microsoft Entra ID, FlowCatalyst, Okta,
/// Keycloak, etc.), strictly separate from consumer Socialite (`dev.tarva.oauth`).
///
/// Manages multi-tenant provider configs, discovery & JWKS caching, session-bound `state`,
/// `nonce`, and PKCE S256 verification, and ID token validation.
public final class OidcManager {

  public static final ServiceKey<OidcManager> KEY = ServiceKey.create("oidc");

  private static final Logger LOG = LoggerFactory.getLogger(OidcManager.class);

  private static final String SESSION_STATES = "_tarva_oidc_states";
  private static final String LEGACY_SESSION_STATE = "_tarva_oidc_state";
  private static final String LEGACY_SESSION_NONCE = "_tarva_oidc_nonce";
  private static final String LEGACY_SESSION_VERIFIER = "_tarva_oidc_verifier";
  private static final int MAX_PENDING_STATES = 10;
  private static final long STATE_TTL_SECONDS = 900L;

  private final InstantSource clock;
  private final ConcurrentHashMap<String, OidcProviderConfig> providers = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, OidcDiscoveryDocument> discoveryCache =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, JsonNode> jwksCache = new ConcurrentHashMap<>();
  private volatile @Nullable OidcFake fake;

  public OidcManager(InstantSource clock) {
    this.clock = clock;
  }

  public OidcManager register(OidcProviderConfig config) {
    providers.put(config.code(), config);
    discoveryCache.remove(config.code());
    jwksCache.remove(config.code());
    return this;
  }

  public @Nullable OidcProviderConfig provider(String code) {
    return providers.get(code);
  }

  /// Generates an authorization redirect URL with cryptographic `state`, `nonce`, and PKCE S256
  /// stored per attempt in the active [Session].
  ///
  /// When a request is in scope whose host differs from `config.redirectUri()`'s host, returns a
  /// redirect to the same path and query on the callback host before creating state, so the
  /// session cookie is written on the origin that will receive the OIDC callback.
  public Response redirect(String providerCode) {
    OidcProviderConfig config = requireProvider(providerCode);
    OidcFake activeFake = fake;
    if (activeFake != null) {
      return Response.redirect(config.redirectUri() + "?code=fake-oidc-code&state=fake-state");
    }
    if (Current.inRequest()) {
      String canonical = canonicalRedirectUrl(Current.request(), config.redirectUri());
      if (canonical != null) {
        return Response.redirect(canonical).withHeader("Cache-Control", "no-store");
      }
    }
    OidcDiscoveryDocument doc = discover(config);
    String state = ApplicationIdentityService.randomToken(24);
    String nonce = ApplicationIdentityService.randomToken(24);
    String verifier = ApplicationIdentityService.randomToken(32);
    String challenge = PassportManager.pkceS256(verifier);

    Session session = Session.current();
    long now = clock.instant().getEpochSecond();
    Map<String, Map<String, Object>> pending = readPendingStates(session);
    pruneExpired(pending, now);
    Map<String, Object> entry = new LinkedHashMap<>(4);
    entry.put("nonce", nonce);
    entry.put("verifier", verifier);
    entry.put("provider", config.code());
    entry.put("created_at", now);
    pending.put(state, entry);
    capOldest(pending, MAX_PENDING_STATES);
    session.put(SESSION_STATES, pending);

    String url = doc.authorizationEndpoint()
        + "?response_type=code"
        + "&client_id=" + encode(config.clientId())
        + "&redirect_uri=" + encode(config.redirectUri())
        + "&scope=" + encode(String.join(" ", config.scopes()))
        + "&state=" + encode(state)
        + "&nonce=" + encode(nonce)
        + "&code_challenge=" + encode(challenge)
        + "&code_challenge_method=S256";
    return Response.redirect(url);
  }

  /// Handles the OIDC redirect callback: verifies `state`, exchanges `code` + PKCE `code_verifier`,
  /// fetches/caches JWKS, verifies the `id_token` signature, `iss`, `aud`, `exp`, `nonce`, and
  /// Entra `tid` allowlist, and returns the verified [OidcIdentity].
  public OidcIdentity handleCallback(String providerCode, Request request) {
    OidcProviderConfig config = requireProvider(providerCode);
    OidcFake activeFake = fake;
    if (activeFake != null) {
      return activeFake.resolve(providerCode);
    }

    String error = request.query("error");
    if (error != null && !error.isBlank()) {
      String desc = request.query("error_description");
      throw OidcException.withCode(
          "provider_error",
          "OIDC provider returned error: " + error
              + (desc != null && !desc.isBlank() ? " (" + desc + ")" : ""));
    }

    String code = request.query("code");
    String state = request.query("state");
    if (code == null || code.isBlank() || state == null || state.isBlank()) {
      throw OidcException.withCode("state_mismatch", "OIDC callback missing code or state");
    }

    Session session = Session.current();
    long now = clock.instant().getEpochSecond();
    Map<String, Map<String, Object>> pending = readPendingStates(session);
    String matchedKey = findStateKey(pending, state);

    String expectedNonce = null;
    String verifier = null;

    if (matchedKey != null) {
      Map<String, Object> entry = pending.get(matchedKey);
      String storedProvider = entry != null ? stringVal(entry.get("provider")) : null;
      if (storedProvider != null && !storedProvider.equals(config.code())) {
        // Belongs to a different provider attempt — do not consume it.
        matchedKey = null;
      } else {
        long createdAt = entry != null ? longVal(entry.get("created_at")) : 0L;
        if (createdAt <= 0L || (now - createdAt) > STATE_TTL_SECONDS) {
          pending.remove(matchedKey);
          savePendingStates(session, pending);
          logStateFailure(config, request, session, pending.size(), true, "expired");
          throw OidcException.withCode(
              "session_expired", "OIDC login session expired; please sign in again");
        }
        expectedNonce = entry != null ? stringVal(entry.get("nonce")) : null;
        verifier = entry != null ? stringVal(entry.get("verifier")) : null;
        pending.remove(matchedKey);
        pruneExpired(pending, now);
        savePendingStates(session, pending);
      }
    }

    if (matchedKey == null) {
      // Rolling-upgrade fallback: read legacy single-slot keys without consuming them on mismatch.
      String legacyState = session.string(LEGACY_SESSION_STATE);
      if (legacyState != null && ApplicationIdentityService.constantTimeEquals(legacyState, state)) {
        expectedNonce = session.string(LEGACY_SESSION_NONCE);
        verifier = session.string(LEGACY_SESSION_VERIFIER);
        session.forget(LEGACY_SESSION_STATE, LEGACY_SESSION_NONCE, LEGACY_SESSION_VERIFIER);
      } else {
        logStateFailure(config, request, session, pending.size(), true, "mismatch");
        throw OidcException.withCode("state_mismatch", "OIDC state mismatch");
      }
    }

    if (verifier == null || verifier.isBlank()) {
      throw OidcException.withCode("state_mismatch", "OIDC PKCE verifier missing from session");
    }

    OidcDiscoveryDocument doc = discover(config);
    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "authorization_code");
    form.put("code", code);
    form.put("redirect_uri", config.redirectUri());
    form.put("client_id", config.clientId());
    form.put("code_verifier", verifier);
    if (config.clientSecret() != null && !config.clientSecret().isBlank()) {
      form.put("client_secret", config.clientSecret());
    }

    ClientResponse tokenResp = Http.form(form).post(doc.tokenEndpoint());
    if (!tokenResp.successful()) {
      throw new OidcException("OIDC token exchange failed with status " + tokenResp.status());
    }
    JsonNode tokenJson = Json.tree(tokenResp.body());
    String idToken = tokenJson.path("id_token").asString("");
    String accessToken = tokenJson.path("access_token").asString("");
    if (idToken.isEmpty()) {
      throw new OidcException("OIDC token response missing id_token");
    }

    JsonNode jwks = fetchJwks(config.code(), doc.jwksUri());
    return OidcJwksVerifier.verifyIdToken(
        config, doc.issuer(), expectedNonce, idToken, accessToken, jwks, clock);
  }

  /// Resolves and caches the OIDC discovery document (or uses explicitly configured endpoints).
  public OidcDiscoveryDocument discover(OidcProviderConfig config) {
    if (config.authorizationEndpoint() != null
        && config.tokenEndpoint() != null
        && config.jwksUri() != null) {
      return new OidcDiscoveryDocument(
          config.issuer(),
          config.authorizationEndpoint(),
          config.tokenEndpoint(),
          config.jwksUri(),
          null,
          null);
    }
    return discoveryCache.computeIfAbsent(config.code(), ignored -> {
      String base = config.issuer().endsWith("/")
          ? config.issuer().substring(0, config.issuer().length() - 1)
          : config.issuer();
      String url = base + "/.well-known/openid-configuration";
      ClientResponse resp = Http.get(url);
      if (!resp.successful()) {
        throw new OidcException("OIDC discovery failed at " + url + " (status " + resp.status() + ")");
      }
      JsonNode doc = Json.tree(resp.body());
      return new OidcDiscoveryDocument(
          doc.path("issuer").asString(config.issuer()),
          doc.path("authorization_endpoint").asString(""),
          doc.path("token_endpoint").asString(""),
          doc.path("jwks_uri").asString(""),
          doc.hasNonNull("userinfo_endpoint") ? doc.get("userinfo_endpoint").asString("") : null,
          doc.hasNonNull("end_session_endpoint")
              ? doc.get("end_session_endpoint").asString("")
              : null);
    });
  }

  private JsonNode fetchJwks(String code, String jwksUri) {
    return jwksCache.computeIfAbsent(code, ignored -> {
      ClientResponse resp = Http.get(jwksUri);
      if (!resp.successful()) {
        throw new OidcException("failed fetching OIDC JWKS from " + jwksUri);
      }
      return Json.tree(resp.body());
    });
  }

  private OidcProviderConfig requireProvider(String code) {
    OidcProviderConfig config = providers.get(code);
    if (config == null) {
      throw new OidcException("unknown OIDC provider '" + code + "'");
    }
    return config;
  }

  void installFake(@Nullable OidcFake fake) {
    this.fake = fake;
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static Map<String, Map<String, Object>> readPendingStates(Session session) {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    Object raw = session.get(SESSION_STATES);
    if (raw instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        if (entry.getKey() instanceof String stateKey && entry.getValue() instanceof Map<?, ?> valMap) {
          Map<String, Object> copy = new LinkedHashMap<>();
          for (Map.Entry<?, ?> kv : valMap.entrySet()) {
            if (kv.getKey() instanceof String k && kv.getValue() != null) {
              copy.put(k, kv.getValue());
            }
          }
          out.put(stateKey, copy);
        }
      }
    }
    return out;
  }

  private static void savePendingStates(Session session, Map<String, Map<String, Object>> pending) {
    if (pending.isEmpty()) {
      session.forget(SESSION_STATES);
    } else {
      session.put(SESSION_STATES, pending);
    }
  }

  private static void pruneExpired(Map<String, Map<String, Object>> pending, long now) {
    Iterator<Map.Entry<String, Map<String, Object>>> it = pending.entrySet().iterator();
    while (it.hasNext()) {
      long createdAt = longVal(it.next().getValue().get("created_at"));
      if (createdAt <= 0L || (now - createdAt) > STATE_TTL_SECONDS) {
        it.remove();
      }
    }
  }

  private static void capOldest(Map<String, Map<String, Object>> pending, int maxEntries) {
    Iterator<String> it = pending.keySet().iterator();
    while (pending.size() > maxEntries && it.hasNext()) {
      it.next();
      it.remove();
    }
  }

  private static @Nullable String findStateKey(
      Map<String, Map<String, Object>> pending, String incoming) {
    String match = null;
    for (String key : pending.keySet()) {
      if (ApplicationIdentityService.constantTimeEquals(key, incoming)) {
        match = key;
      }
    }
    return match;
  }

  private static @Nullable String stringVal(@Nullable Object value) {
    return value == null ? null : value.toString();
  }

  private static long longVal(@Nullable Object value) {
    if (value instanceof Number n) {
      return n.longValue();
    }
    if (value instanceof String s) {
      try {
        return Long.parseLong(s);
      } catch (NumberFormatException ignored) {
        return 0L;
      }
    }
    return 0L;
  }

  private static @Nullable String canonicalRedirectUrl(Request request, String redirectUri) {
    String requestHost = extractRequestHost(request);
    if (requestHost == null) {
      return null;
    }
    URI target;
    try {
      target = URI.create(redirectUri);
    } catch (IllegalArgumentException e) {
      return null;
    }
    String scheme = target.getScheme();
    String callbackHost = target.getHost();
    if (scheme == null
        || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
        || callbackHost == null
        || callbackHost.isBlank()) {
      return null;
    }
    if (requestHost.equalsIgnoreCase(callbackHost)) {
      return null;
    }
    StringBuilder out = new StringBuilder();
    out.append(scheme.toLowerCase(Locale.ROOT)).append("://").append(callbackHost);
    if (target.getPort() > 0) {
      out.append(':').append(target.getPort());
    }
    out.append(request.path());
    if (request.rawQuery() != null && !request.rawQuery().isEmpty()) {
      out.append('?').append(request.rawQuery());
    }
    return out.toString();
  }

  private static @Nullable String extractRequestHost(Request request) {
    String raw = request.header("X-Forwarded-Host");
    if (raw != null && !raw.isBlank()) {
      int comma = raw.indexOf(',');
      raw = (comma >= 0 ? raw.substring(0, comma) : raw).strip();
    } else {
      raw = request.header("Host");
      if (raw != null) {
        raw = raw.strip();
      }
    }
    if (raw == null || raw.isEmpty()) {
      return null;
    }
    if (raw.startsWith("[")) {
      int end = raw.indexOf(']');
      if (end > 1) {
        return raw.substring(1, end).toLowerCase(Locale.ROOT);
      }
      return null;
    }
    int colon = raw.indexOf(':');
    String host = colon >= 0 ? raw.substring(0, colon) : raw;
    return host.isEmpty() ? null : host.toLowerCase(Locale.ROOT);
  }

  private static void logStateFailure(
      OidcProviderConfig config,
      Request request,
      Session session,
      int pendingCount,
      boolean stateReceived,
      String reason) {
    String redirectHost = null;
    try {
      redirectHost = URI.create(config.redirectUri()).getHost();
    } catch (IllegalArgumentException ignored) {
      // ignore
    }
    LOG.warn(
        "OIDC state {} provider={} request_host={} redirect_uri_host={} session_authenticated={} pending_state_count={} state_received={}",
        reason,
        config.code(),
        extractRequestHost(request),
        redirectHost,
        session.userId() != null,
        pendingCount,
        stateReceived);
  }
}
