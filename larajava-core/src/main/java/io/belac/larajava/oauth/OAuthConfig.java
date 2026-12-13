package io.belac.larajava.oauth;

import io.belac.larajava.ValueBased;
import java.util.List;

/// Credentials and redirect configuration for an [OAuthProvider].
@ValueBased
public record OAuthConfig(
    String clientId,
    String clientSecret,
    String redirectUri,
    List<String> scopes,
    boolean pkce) {

  public OAuthConfig {
    scopes = List.copyOf(scopes);
  }

  public static OAuthConfig of(String clientId, String clientSecret, String redirectUri) {
    return new OAuthConfig(clientId, clientSecret, redirectUri, List.of(), true);
  }
}
