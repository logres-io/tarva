package dev.seroni.oidc;

import dev.seroni.ValueBased;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Configuration for a B2B Enterprise OIDC Identity Provider (Microsoft Entra ID, FlowCatalyst,
/// Okta, Keycloak, etc.), strictly separate from consumer Socialite (`dev.seroni.oauth`).
@ValueBased
public record OidcProviderConfig(
    String code,
    String issuer,
    String clientId,
    @Nullable String clientSecret,
    String redirectUri,
    List<String> scopes,
    Set<String> allowedTenantIds,
    Map<String, String> roleMapping,
    @Nullable String authorizationEndpoint,
    @Nullable String tokenEndpoint,
    @Nullable String jwksUri) {

  public static final List<String> DEFAULT_SCOPES = List.of("openid", "profile", "email");

  public OidcProviderConfig {
    scopes = List.copyOf(scopes);
    allowedTenantIds = Set.copyOf(allowedTenantIds);
    roleMapping = Map.copyOf(roleMapping);
  }

  /// Single-tenant Microsoft Entra ID (Azure AD v2.0) provider pinned to `entraTenantId`.
  public static OidcProviderConfig entraSingleTenant(
      String code,
      String entraTenantId,
      String clientId,
      @Nullable String clientSecret,
      String redirectUri) {
    String issuer = "https://login.microsoftonline.com/" + entraTenantId + "/v2.0";
    return new OidcProviderConfig(
        code, issuer, clientId, clientSecret, redirectUri, DEFAULT_SCOPES,
        Set.of(entraTenantId), Map.of(), null, null, null);
  }

  /// Multi-tenant Microsoft Entra ID (`organizations`) provider enforcing `allowedTenantIds` on
  /// the verified ID token's `tid` claim.
  public static OidcProviderConfig entraMultiTenant(
      String code,
      Set<String> allowedTenantIds,
      String clientId,
      @Nullable String clientSecret,
      String redirectUri) {
    return new OidcProviderConfig(
        code,
        "https://login.microsoftonline.com/organizations/v2.0",
        clientId,
        clientSecret,
        redirectUri,
        DEFAULT_SCOPES,
        allowedTenantIds,
        Map.of(),
        null,
        null,
        null);
  }

  /// Generic standard OpenID Connect provider (FlowCatalyst, Okta, Auth0, Keycloak, Ping).
  public static OidcProviderConfig generic(
      String code,
      String issuer,
      String clientId,
      @Nullable String clientSecret,
      String redirectUri) {
    return new OidcProviderConfig(
        code, issuer, clientId, clientSecret, redirectUri, DEFAULT_SCOPES,
        Set.of(), Map.of(), null, null, null);
  }

  public OidcProviderConfig withRoleMapping(Map<String, String> mapping) {
    return new OidcProviderConfig(
        code, issuer, clientId, clientSecret, redirectUri, scopes, allowedTenantIds,
        mapping, authorizationEndpoint, tokenEndpoint, jwksUri);
  }

  public OidcProviderConfig withEndpoints(
      String authorizationEndpoint, String tokenEndpoint, String jwksUri) {
    return new OidcProviderConfig(
        code, issuer, clientId, clientSecret, redirectUri, scopes, allowedTenantIds,
        roleMapping, authorizationEndpoint, tokenEndpoint, jwksUri);
  }
}
