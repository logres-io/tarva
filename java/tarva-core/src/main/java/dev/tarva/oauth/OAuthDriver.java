package dev.tarva.oauth;

import dev.tarva.foundation.Current;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.session.Session;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Fluent per-request OAuth driver handle (matching Laravel Socialite's `Socialite::driver(...)`).
public final class OAuthDriver {

  private static final Logger LOG = LoggerFactory.getLogger(OAuthDriver.class);

  private static final String STATES_KEY = "_oauth_states";
  private static final String LEGACY_STATE_KEY = "_oauth_state";
  private static final String LEGACY_VERIFIER_KEY = "_oauth_verifier";
  private static final int MAX_PENDING_STATES = 10;
  private static final long STATE_TTL_SECONDS = 900L;

  private final OAuthProvider provider;
  private final @Nullable OAuthUser fakedUser;
  private final List<String> extraScopes = new ArrayList<>();
  private final Map<String, String> extraParams = new LinkedHashMap<>();
  private boolean stateless;

  OAuthDriver(OAuthProvider provider, @Nullable OAuthUser fakedUser) {
    this.provider = provider;
    this.fakedUser = fakedUser;
  }

  public OAuthDriver scopes(String... scopes) {
    for (String scope : scopes) {
      extraScopes.add(scope);
    }
    return this;
  }

  public OAuthDriver with(Map<String, String> params) {
    extraParams.putAll(params);
    return this;
  }

  public OAuthDriver stateless() {
    this.stateless = true;
    return this;
  }

  /// Generates the authorization redirect URL, stores CSRF `state` and PKCE verifier per attempt
  /// in the session (unless [#stateless()]), and returns a `302` redirect [Response].
  ///
  /// When a stateful request arrives on a host other than the provider's configured `redirectUri`
  /// host, redirects to the same path and query on the callback host before creating state.
  public Response redirect() {
    if (!stateless && fakedUser == null && Current.inRequest()) {
      String redirectUri = provider.redirectUri();
      if (redirectUri != null && !redirectUri.isBlank()) {
        String canonical = canonicalRedirectUrl(Current.request(), redirectUri);
        if (canonical != null) {
          return Response.redirect(canonical).withHeader("Cache-Control", "no-store");
        }
      }
    }
    OAuthAuthorization auth = provider.buildAuthorization(extraScopes, extraParams);
    if (!stateless && Session.isBound()) {
      Session session = Session.current();
      long now = currentEpochSeconds();
      Map<String, Map<String, Object>> pending = readPendingStates(session);
      pruneExpired(pending, now);
      Map<String, Object> entry = new LinkedHashMap<>(3);
      entry.put("provider", provider.name());
      entry.put("created_at", now);
      if (auth.codeVerifier() != null) {
        entry.put("verifier", auth.codeVerifier());
      }
      pending.put(auth.state(), entry);
      capOldest(pending, MAX_PENDING_STATES);
      session.put(STATES_KEY, pending);
    }
    return Response.redirect(auth.url());
  }

  /// Handles the provider callback on `request`, verifying CSRF `state` (unless [#stateless()]),
  /// exchanging `code` (with PKCE verifier if stored), and returning the normalized [OAuthUser].
  public OAuthUser user(Request request) {
    if (fakedUser != null) {
      return fakedUser;
    }
    String error = request.query("error");
    if (error != null && !error.isEmpty()) {
      String desc = request.query("error_description");
      throw OAuthException.withCode(
          "provider_error",
          "OAuth provider '" + provider.name() + "' returned error: " + error
              + (desc != null ? " (" + desc + ")" : ""));
    }
    String verifier = null;
    if (!stateless) {
      if (!Session.isBound()) {
        throw new OAuthException(
            "OAuth state verification requires StartSession middleware (or call stateless())");
      }
      Session session = Session.current();
      String actualState = request.query("state");
      if (actualState == null || actualState.isBlank()) {
        logStateFailure(request, session, readPendingStates(session).size(), false, "mismatch");
        throw OAuthException.withCode("state_mismatch", "Invalid OAuth state parameter");
      }

      long now = currentEpochSeconds();
      Map<String, Map<String, Object>> pending = readPendingStates(session);
      String matchedKey = findStateKey(pending, actualState);

      if (matchedKey != null) {
        Map<String, Object> entry = pending.get(matchedKey);
        String storedProvider = entry != null ? stringVal(entry.get("provider")) : null;
        if (storedProvider != null && !storedProvider.equals(provider.name())) {
          matchedKey = null;
        } else {
          long createdAt = entry != null ? longVal(entry.get("created_at")) : 0L;
          if (createdAt <= 0L || (now - createdAt) > STATE_TTL_SECONDS) {
            pending.remove(matchedKey);
            savePendingStates(session, pending);
            logStateFailure(request, session, pending.size(), true, "expired");
            throw OAuthException.withCode(
                "session_expired", "OAuth login session expired; please sign in again");
          }
          verifier = entry != null ? stringVal(entry.get("verifier")) : null;
          pending.remove(matchedKey);
          pruneExpired(pending, now);
          savePendingStates(session, pending);
        }
      }

      if (matchedKey == null) {
        // Rolling-upgrade fallback: read legacy single-slot keys without consuming on mismatch.
        String legacyState = session.string(LEGACY_STATE_KEY);
        if (legacyState != null && constantTimeEquals(legacyState, actualState)) {
          verifier = session.string(LEGACY_VERIFIER_KEY);
          session.forget(LEGACY_STATE_KEY, LEGACY_VERIFIER_KEY);
        } else {
          logStateFailure(request, session, pending.size(), true, "mismatch");
          throw OAuthException.withCode("state_mismatch", "Invalid OAuth state parameter");
        }
      }
    }
    String code = request.query("code");
    if (code == null || code.isEmpty()) {
      throw new OAuthException("OAuth callback missing authorization code");
    }
    return provider.exchangeCode(code, verifier);
  }

  public OAuthUser userFromToken(String accessToken) {
    if (fakedUser != null) {
      return fakedUser;
    }
    return provider.userFromToken(accessToken);
  }

  private static long currentEpochSeconds() {
    if (Current.hasApp()) {
      return Current.app().clock().instant().getEpochSecond();
    }
    return Instant.now().getEpochSecond();
  }

  private static boolean constantTimeEquals(String a, String b) {
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }

  private static Map<String, Map<String, Object>> readPendingStates(Session session) {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    Object raw = session.get(STATES_KEY);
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
      session.forget(STATES_KEY);
    } else {
      session.put(STATES_KEY, pending);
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
      if (constantTimeEquals(key, incoming)) {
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

  private void logStateFailure(
      Request request, Session session, int pendingCount, boolean stateReceived, String reason) {
    String redirectHost = null;
    String redirectUri = provider.redirectUri();
    if (redirectUri != null && !redirectUri.isBlank()) {
      try {
        redirectHost = URI.create(redirectUri).getHost();
      } catch (IllegalArgumentException ignored) {
        // ignore
      }
    }
    LOG.warn(
        "OAuth state {} provider={} request_host={} redirect_uri_host={} session_authenticated={} pending_state_count={} state_received={}",
        reason,
        provider.name(),
        extractRequestHost(request),
        redirectHost,
        session.userId() != null,
        pendingCount,
        stateReceived);
  }
}
