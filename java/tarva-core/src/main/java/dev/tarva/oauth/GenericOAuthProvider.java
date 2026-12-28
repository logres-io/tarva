package dev.tarva.oauth;

import dev.tarva.httpclient.ClientResponse;
import dev.tarva.httpclient.Http;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Generic OpenID Connect / OAuth 2.0 provider configured with explicit authorization, token, and
/// userinfo endpoints. [OAuthUser#email()] is `null` unless the provider sends `email_verified`; what it
/// did send is in [OAuthUser#raw()].
public final class GenericOAuthProvider extends AbstractOAuthProvider {

  private final String name;
  private final String authorizationUrl;
  private final String tokenUrl;
  private final String userInfoUrl;
  private final List<String> defaultScopes;

  public GenericOAuthProvider(
      String name,
      OAuthConfig config,
      String authorizationUrl,
      String tokenUrl,
      String userInfoUrl,
      List<String> defaultScopes) {
    super(config);
    this.name = name;
    this.authorizationUrl = authorizationUrl;
    this.tokenUrl = tokenUrl;
    this.userInfoUrl = userInfoUrl;
    this.defaultScopes = List.copyOf(defaultScopes);
  }

  @Override
  public String name() {
    return name;
  }

  @Override
  protected String authorizationEndpoint() {
    return authorizationUrl;
  }

  @Override
  protected String tokenEndpoint() {
    return tokenUrl;
  }

  @Override
  protected List<String> defaultScopes() {
    return defaultScopes;
  }

  @Override
  @SuppressWarnings("unchecked")
  protected Map<String, @Nullable Object> fetchUserProfile(String accessToken) {
    ClientResponse res = Http.acceptJson().token(accessToken).get(userInfoUrl);
    if (!res.successful()) {
      throw new OAuthException(
          "OAuth userinfo fetch failed for '" + name + "' with HTTP " + res.status());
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
      id = stringField(profile, "id");
    }
    if (id == null) {
      throw new OAuthException("OAuth userinfo response missing sub/id for '" + name + "'");
    }
    String avatar = stringField(profile, "picture");
    if (avatar == null) {
      avatar = stringField(profile, "avatar_url");
    }
    String nick = stringField(profile, "preferred_username");
    if (nick == null) {
      nick = stringField(profile, "nickname");
    }
    return new OAuthUser(
        name,
        id,
        nick,
        stringField(profile, "name"),
        verifiedEmail(profile),
        avatar,
        token,
        refreshToken,
        expiresIn,
        profile);
  }
}
