package io.belac.larajava.oauth;

import io.belac.larajava.httpclient.ClientResponse;
import io.belac.larajava.httpclient.Http;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Built-in Google OAuth 2.0 / OpenID Connect provider (reads `GOOGLE_CLIENT_ID`,
/// `GOOGLE_CLIENT_SECRET`, `GOOGLE_REDIRECT_URI`).
public final class GoogleProvider extends AbstractOAuthProvider {

  public GoogleProvider(OAuthConfig config) {
    super(config);
  }

  @Override
  public String name() {
    return "google";
  }

  @Override
  protected String authorizationEndpoint() {
    return "https://accounts.google.com/o/oauth2/v2/auth";
  }

  @Override
  protected String tokenEndpoint() {
    return "https://oauth2.googleapis.com/token";
  }

  @Override
  protected List<String> defaultScopes() {
    return List.of("openid", "profile", "email");
  }

  @Override
  @SuppressWarnings("unchecked")
  protected Map<String, @Nullable Object> fetchUserProfile(String accessToken) {
    ClientResponse res =
        Http.acceptJson()
            .token(accessToken)
            .get("https://openidconnect.googleapis.com/v1/userinfo");
    if (!res.successful()) {
      throw new OAuthException("Google userinfo fetch failed with HTTP " + res.status());
    }
    return res.json(Map.class);
  }

  @Override
  protected OAuthUser mapUser(
      Map<String, @Nullable Object> profile,
      String token,
      @Nullable String refreshToken,
      @Nullable Long expiresIn) {
    String id = stringField(profile, "sub");
    if (id == null) {
      throw new OAuthException("Google userinfo response missing sub");
    }
    return new OAuthUser(
        name(),
        id,
        stringField(profile, "preferred_username"),
        stringField(profile, "name"),
        stringField(profile, "email"),
        stringField(profile, "picture"),
        token,
        refreshToken,
        expiresIn,
        profile);
  }
}
