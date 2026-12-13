package io.belac.larajava.oauth;

import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.Session;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Fluent per-request OAuth driver handle (matching Laravel Socialite's `Socialite::driver(...)`).
public final class OAuthDriver {

  private static final String STATE_KEY = "_oauth_state";
  private static final String VERIFIER_KEY = "_oauth_verifier";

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

  /// Generates the authorization redirect URL, stores CSRF `state` and PKCE verifier in the
  /// session (unless [#stateless()]), and returns a `302` redirect [Response].
  public Response redirect() {
    OAuthAuthorization auth = provider.buildAuthorization(extraScopes, extraParams);
    if (!stateless && Session.isBound()) {
      Session session = Session.current();
      session.put(STATE_KEY, auth.state());
      if (auth.codeVerifier() != null) {
        session.put(VERIFIER_KEY, auth.codeVerifier());
      } else {
        session.forget(VERIFIER_KEY);
      }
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
      throw new OAuthException(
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
      String expectedState = session.pull(STATE_KEY, String.class);
      verifier = session.pull(VERIFIER_KEY, String.class);
      String actualState = request.query("state");
      if (expectedState == null
          || actualState == null
          || !MessageDigest.isEqual(
              expectedState.getBytes(StandardCharsets.UTF_8),
              actualState.getBytes(StandardCharsets.UTF_8))) {
        throw new OAuthException("Invalid OAuth state parameter");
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
}
