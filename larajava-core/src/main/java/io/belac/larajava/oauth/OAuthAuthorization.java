package io.belac.larajava.oauth;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// Generated authorization redirect URL along with its CSRF `state` and optional PKCE verifier.
@ValueBased
public record OAuthAuthorization(String url, String state, @Nullable String codeVerifier) {}
