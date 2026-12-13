package io.belac.larajava.oauth;

import io.belac.larajava.ValueBased;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Normalized user profile returned after an OAuth / OpenID Connect login (matching Laravel
/// Socialite's `User`).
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
