package io.belac.larajava.oauth;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Provider implementation for an OAuth 2.0 / OpenID Connect identity provider.
public interface OAuthProvider {

  String name();

  OAuthAuthorization buildAuthorization(
      List<String> extraScopes, Map<String, String> extraParams);

  OAuthUser exchangeCode(String code, @Nullable String codeVerifier);

  OAuthUser userFromToken(String accessToken);
}
