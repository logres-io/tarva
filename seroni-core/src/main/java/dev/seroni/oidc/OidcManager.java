package dev.seroni.oidc;

import dev.seroni.foundation.ServiceKey;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.httpclient.Http;
import dev.seroni.httpclient.ClientResponse;
import dev.seroni.identity.ApplicationIdentityService;
import dev.seroni.json.Json;
import dev.seroni.passport.PassportManager;
import dev.seroni.session.Session;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// Enterprise OpenID Connect Relying Party manager (Microsoft Entra ID, FlowCatalyst, Okta,
/// Keycloak, etc.), strictly separate from consumer Socialite (`dev.seroni.oauth`).
///
/// Manages multi-tenant provider configs, discovery & JWKS caching, session-bound `state`,
/// `nonce`, and PKCE S256 verification, and ID token validation.
public final class OidcManager {

  public static final ServiceKey<OidcManager> KEY = ServiceKey.create("oidc");

  private static final String SESSION_STATE = "_seroni_oidc_state";
  private static final String SESSION_NONCE = "_seroni_oidc_nonce";
  private static final String SESSION_VERIFIER = "_seroni_oidc_verifier";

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
  /// stored in the active [Session].
  public Response redirect(String providerCode) {
    OidcProviderConfig config = requireProvider(providerCode);
    OidcFake activeFake = fake;
    if (activeFake != null) {
      return Response.redirect(config.redirectUri() + "?code=fake-oidc-code&state=fake-state");
    }
    OidcDiscoveryDocument doc = discover(config);
    String state = ApplicationIdentityService.randomToken(24);
    String nonce = ApplicationIdentityService.randomToken(24);
    String verifier = ApplicationIdentityService.randomToken(32);
    String challenge = PassportManager.pkceS256(verifier);

    Session session = Session.current();
    session.put(SESSION_STATE, state);
    session.put(SESSION_NONCE, nonce);
    session.put(SESSION_VERIFIER, verifier);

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

    String code = request.query("code");
    String state = request.query("state");
    if (code == null || code.isBlank() || state == null || state.isBlank()) {
      throw new OidcException("OIDC callback missing code or state");
    }
    Session session = Session.current();
    String expectedState = session.string(SESSION_STATE);
    String expectedNonce = session.string(SESSION_NONCE);
    String verifier = session.string(SESSION_VERIFIER);
    session.forget(SESSION_STATE, SESSION_NONCE, SESSION_VERIFIER);

    if (expectedState == null || !ApplicationIdentityService.constantTimeEquals(expectedState, state)) {
      throw new OidcException("OIDC state mismatch");
    }
    if (verifier == null || verifier.isBlank()) {
      throw new OidcException("OIDC PKCE verifier missing from session");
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
}
