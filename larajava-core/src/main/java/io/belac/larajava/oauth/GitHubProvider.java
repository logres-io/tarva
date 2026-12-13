package io.belac.larajava.oauth;

import io.belac.larajava.httpclient.ClientResponse;
import io.belac.larajava.httpclient.Http;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Built-in GitHub OAuth 2.0 provider (reads `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`,
/// `GITHUB_REDIRECT_URI`).
public final class GitHubProvider extends AbstractOAuthProvider {

  public GitHubProvider(OAuthConfig config) {
    super(config);
  }

  @Override
  public String name() {
    return "github";
  }

  @Override
  protected String authorizationEndpoint() {
    return "https://github.com/login/oauth/authorize";
  }

  @Override
  protected String tokenEndpoint() {
    return "https://github.com/login/oauth/access_token";
  }

  @Override
  protected List<String> defaultScopes() {
    return List.of("read:user", "user:email");
  }

  @Override
  @SuppressWarnings("unchecked")
  protected Map<String, @Nullable Object> fetchUserProfile(String accessToken) {
    ClientResponse res =
        Http.acceptJson()
            .token(accessToken)
            .userAgent("Larajava-OAuth")
            .get("https://api.github.com/user");
    if (!res.successful()) {
      throw new OAuthException("GitHub user profile fetch failed with HTTP " + res.status());
    }
    Map<String, @Nullable Object> profile = new LinkedHashMap<>(res.json(Map.class));
    if (profile.get("email") == null) {
      String email = fetchPrimaryEmail(accessToken);
      if (email != null) {
        profile.put("email", email);
      }
    }
    return profile;
  }

  @SuppressWarnings("unchecked")
  private @Nullable String fetchPrimaryEmail(String accessToken) {
    ClientResponse res =
        Http.acceptJson()
            .token(accessToken)
            .userAgent("Larajava-OAuth")
            .get("https://api.github.com/user/emails");
    if (!res.successful()) {
      return null;
    }
    List<Object> emails = res.json(List.class);
    for (Object item : emails) {
      if (item instanceof Map<?, ?> m
          && Boolean.TRUE.equals(m.get("primary"))
          && Boolean.TRUE.equals(m.get("verified"))) {
        Object e = m.get("email");
        if (e != null) {
          return e.toString();
        }
      }
    }
    return null;
  }

  @Override
  protected OAuthUser mapUser(
      Map<String, @Nullable Object> profile,
      String token,
      @Nullable String refreshToken,
      @Nullable Long expiresIn) {
    String id = stringField(profile, "id");
    if (id == null) {
      throw new OAuthException("GitHub user profile missing id");
    }
    return new OAuthUser(
        name(),
        id,
        stringField(profile, "login"),
        stringField(profile, "name"),
        stringField(profile, "email"),
        stringField(profile, "avatar_url"),
        token,
        refreshToken,
        expiresIn,
        profile);
  }
}
