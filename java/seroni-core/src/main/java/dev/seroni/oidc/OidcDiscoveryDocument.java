package dev.seroni.oidc;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

@ValueBased
public record OidcDiscoveryDocument(
    String issuer,
    String authorizationEndpoint,
    String tokenEndpoint,
    String jwksUri,
    @Nullable String userinfoEndpoint,
    @Nullable String endSessionEndpoint) {}
