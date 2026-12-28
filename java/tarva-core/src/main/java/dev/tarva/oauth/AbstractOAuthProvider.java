package dev.tarva.oauth;

import dev.tarva.httpclient.ClientResponse;
import dev.tarva.httpclient.Http;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Shared OAuth 2.0 authorization, PKCE S256, and token-exchange plumbing used by built-in and
/// custom [OAuthProvider] implementations.
public abstract class AbstractOAuthProvider implements OAuthProvider {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();

  protected final OAuthConfig config;

  protected AbstractOAuthProvider(OAuthConfig config) {
    this.config = config;
  }

  protected abstract String authorizationEndpoint();

  protected abstract String tokenEndpoint();

  protected abstract List<String> defaultScopes();

  protected abstract Map<String, @Nullable Object> fetchUserProfile(String accessToken);

  protected abstract OAuthUser mapUser(
      Map<String, @Nullable Object> profile,
      String token,
      @Nullable String refreshToken,
      @Nullable Long expiresIn);

  protected String scopeSeparator() {
    return " ";
  }

  @Override
  public OAuthAuthorization buildAuthorization(
      List<String> extraScopes, Map<String, String> extraParams) {
    String state = randomUrlSafe(32);
    String verifier = config.pkce() ? randomUrlSafe(48) : null;

    Set<String> mergedScopes = new LinkedHashSet<>();
    if (config.scopes().isEmpty()) {
      mergedScopes.addAll(defaultScopes());
    } else {
      mergedScopes.addAll(config.scopes());
    }
    mergedScopes.addAll(extraScopes);

    Map<String, String> params = new LinkedHashMap<>();
    params.put("client_id", config.clientId());
    params.put("redirect_uri", config.redirectUri());
    params.put("response_type", "code");
    params.put("state", state);
    if (!mergedScopes.isEmpty()) {
      params.put("scope", String.join(scopeSeparator(), mergedScopes));
    }
    if (verifier != null) {
      params.put("code_challenge", s256Challenge(verifier));
      params.put("code_challenge_method", "S256");
    }
    params.putAll(extraParams);

    StringBuilder url = new StringBuilder(authorizationEndpoint());
    url.append(authorizationEndpoint().contains("?") ? '&' : '?');
    boolean first = true;
    for (Map.Entry<String, String> entry : params.entrySet()) {
      if (!first) {
        url.append('&');
      }
      first = false;
      url.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
    }
    return new OAuthAuthorization(url.toString(), state, verifier);
  }

  @Override
  @SuppressWarnings("unchecked")
  public OAuthUser exchangeCode(String code, @Nullable String codeVerifier) {
    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "authorization_code");
    form.put("client_id", config.clientId());
    form.put("client_secret", config.clientSecret());
    form.put("redirect_uri", config.redirectUri());
    form.put("code", code);
    if (codeVerifier != null && !codeVerifier.isEmpty()) {
      form.put("code_verifier", codeVerifier);
    }

    ClientResponse res = Http.acceptJson().form(form).post(tokenEndpoint());
    if (!res.successful()) {
      throw new OAuthException(
          "OAuth token exchange failed for provider '" + name() + "' with HTTP " + res.status());
    }
    Map<String, @Nullable Object> body;
    try {
      body = res.json(Map.class);
    } catch (RuntimeException e) {
      throw new OAuthException(
          "OAuth token endpoint returned malformed JSON for '" + name() + "'", e);
    }
    if (body == null) {
      throw new OAuthException(
          "OAuth token endpoint returned empty JSON object for '" + name() + "'");
    }
    Object err = body.get("error");
    if (err != null) {
      throw new OAuthException("OAuth token error from '" + name() + "': " + err);
    }
    String token = stringField(body, "access_token");
    if (token == null || token.isEmpty()) {
      throw new OAuthException("OAuth token response missing access_token for '" + name() + "'");
    }
    String refresh = stringField(body, "refresh_token");
    Long expiresIn = longField(body, "expires_in");
    Map<String, @Nullable Object> profile = fetchUserProfile(token);
    return mapUser(profile, token, refresh, expiresIn);
  }

  @Override
  public OAuthUser userFromToken(String accessToken) {
    Map<String, @Nullable Object> profile = fetchUserProfile(accessToken);
    return mapUser(profile, accessToken, null, null);
  }

  @Override
  public String redirectUri() {
    return config.redirectUri();
  }

  protected static @Nullable String stringField(Map<String, @Nullable Object> map, String key) {
    Object v = map.get(key);
    return v == null ? null : v.toString();
  }

  protected static @Nullable Long longField(Map<String, @Nullable Object> map, String key) {
    Object v = map.get(key);
    if (v instanceof Number n) {
      return n.longValue();
    }
    if (v instanceof String s) {
      try {
        return Long.parseLong(s);
      } catch (NumberFormatException ignored) {
        return null;
      }
    }
    return null;
  }

  /// The profile's `email`, or `null` unless the provider says `email_verified`. Anyone could claim an
  /// unverified address, so an app that finds its users by address must never be given one.
  protected static @Nullable String verifiedEmail(Map<String, @Nullable Object> profile) {
    return "true".equalsIgnoreCase(stringField(profile, "email_verified"))
        ? stringField(profile, "email")
        : null;
  }

  static String s256Challenge(String verifier) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
      return B64_URL.encodeToString(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static String randomUrlSafe(int bytes) {
    byte[] buf = new byte[bytes];
    RANDOM.nextBytes(buf);
    return B64_URL.encodeToString(buf);
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
