package dev.tarva.oauth;

import dev.tarva.ValueBased;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Normalized user profile returned after an OAuth / OpenID Connect login (matching Laravel
/// Socialite's `User`). The built-in providers set `email` only to an address that the provider says is
/// verified; `raw` has everything it said.
@ValueBased
public record OAuthUser(
    String provider,
    String id,
    @Nullable String nickname,
    @Nullable String name,
    @Nullable String email,
    @Nullable String avatar,
    String token,
    @Nullable String refreshToken,
    @Nullable Long expiresIn,
    Map<String, @Nullable Object> raw) {

  public OAuthUser {
    raw = Collections.unmodifiableMap(new LinkedHashMap<>(raw));
  }
}
