package dev.tarva.oauth;

import dev.tarva.httpclient.ClientResponse;
import dev.tarva.httpclient.Http;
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
            .userAgent("Tarva-OAuth")
            .get("https://api.github.com/user");
    if (!res.successful()) {
      throw new OAuthException("GitHub user profile fetch failed with HTTP " + res.status());
    }
    Map<String, @Nullable Object> profile = new LinkedHashMap<>(res.json(Map.class));
    ClientResponse emails =
        Http.acceptJson()
            .token(accessToken)
            .userAgent("Tarva-OAuth")
            .get("https://api.github.com/user/emails");
    if (emails.successful()) {
      profile.put("emails", emails.json(List.class));
    }
    return profile;
  }

  /// The public address if GitHub lists it as verified, or else the primary one if that is.
  private static @Nullable String listedEmail(Map<String, @Nullable Object> profile) {
    if (!(profile.get("emails") instanceof List<?> emails)) {
      return null;
    }
    String shown = stringField(profile, "email");
    String primary = null;
    for (Object item : emails) {
      if (item instanceof Map<?, ?> m
          && Boolean.TRUE.equals(m.get("verified"))
          && m.get("email") instanceof String email) {
        if (email.equalsIgnoreCase(shown)) {
          return email;
        }
        if (Boolean.TRUE.equals(m.get("primary"))) {
          primary = email;
        }
      }
    }
    return primary;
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
        listedEmail(profile),
        stringField(profile, "avatar_url"),
        token,
        refreshToken,
        expiresIn,
        profile);
  }
}
