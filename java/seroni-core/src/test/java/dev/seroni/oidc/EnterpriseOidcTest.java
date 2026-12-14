package dev.seroni.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.config.Env;
import dev.seroni.crypt.Encrypter;
import dev.seroni.crypto.pq.SigningAlgorithm;
import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.httpclient.FakeResponse;
import dev.seroni.httpclient.HttpFake;
import dev.seroni.identity.WorkforcePrincipal;
import dev.seroni.json.Json;
import dev.seroni.session.SessionManager;
import dev.seroni.session.StartSession;
import dev.seroni.testing.TestClient;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

final class EnterpriseOidcTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final InstantSource CLOCK = InstantSource.fixed(NOW);
  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

  @Test
  void entraMultiTenantVerifiesRs256IdTokenMapsRolesAndEnforcesAllowedTenantIds() throws Exception {
    KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
    kpg.initialize(2048);
    KeyPair rsa = kpg.generateKeyPair();
    RSAPublicKey pub = (RSAPublicKey) rsa.getPublic();
    JsonNode jwks = Json.tree(Json.bytes(Map.of(
        "keys",
        List.of(Map.of(
            "kty", "RSA",
            "kid", "entra-k1",
            "alg", "RS256",
            "n", b64Unsigned(pub.getModulus()),
            "e", b64Unsigned(pub.getPublicExponent()))))));

    OidcProviderConfig entra = OidcProviderConfig.entraMultiTenant(
            "entra", Set.of("tenant-allowed"), "client-123", "secret-xyz", "https://app.test/sso/entra/cb")
        .withRoleMapping(Map.of("Entra.Admins", "platform_admin"));

    String validIdToken = signRs256(
        rsa,
        "entra-k1",
        Map.of(
            "iss", "https://login.microsoftonline.com/tenant-allowed/v2.0",
            "aud", "client-123",
            "sub", "entra-sub-1",
            "oid", "oid-abc",
            "tid", "tenant-allowed",
            "email", "alice@contoso.com",
            "name", "Alice",
            "nonce", "nonce-1",
            "roles", List.of("Entra.Admins"),
            "exp", NOW.plusSeconds(600).getEpochSecond()));

    OidcIdentity identity = OidcJwksVerifier.verifyIdToken(
        entra,
        "https://login.microsoftonline.com/{tenantid}/v2.0",
        "nonce-1",
        validIdToken,
        "access-tok",
        jwks,
        CLOCK);

    assertThat(identity.tenantId()).isEqualTo("tenant-allowed");
    assertThat(identity.subject()).isEqualTo("entra-sub-1");
    assertThat(identity.claims()).containsEntry("oid", "oid-abc");
    assertThat(identity.mappedRoles()).contains("platform_admin");
    WorkforcePrincipal principal =
        identity.toWorkforcePrincipal("wf_1", "tenant-allowed", Set.of("billing:read"));
    assertThat(principal.managesCredentialsExternally()).isTrue();
    assertThat(principal.roles()).contains("platform_admin");

    // Disallowed tenant is rejected even with valid RSA signature
    String wrongTenantToken = signRs256(
        rsa,
        "entra-k1",
        Map.of(
            "iss", "https://login.microsoftonline.com/tenant-evil/v2.0",
            "aud", "client-123",
            "sub", "entra-sub-2",
            "tid", "tenant-evil",
            "nonce", "nonce-1",
            "exp", NOW.plusSeconds(600).getEpochSecond()));

    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            entra,
            "https://login.microsoftonline.com/{tenantid}/v2.0",
            "nonce-1",
            wrongTenantToken,
            null,
            jwks,
            CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("allowedTenantIds");

    // Nonce mismatch is rejected
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            entra,
            "https://login.microsoftonline.com/{tenantid}/v2.0",
            "wrong-nonce",
            validIdToken,
            null,
            jwks,
            CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("nonce");
  }

  @Test
  void genericOidcSupportsPostQuantumMlDsa65IdTokensEndToEndViaHttpFake() {
    SigningKeyPair pqIdpKey = SigningKeyPair.generate("fc-pq-1", SigningAlgorithm.ML_DSA_65, CLOCK);
    OidcProviderConfig fc = OidcProviderConfig.generic(
        "flowcatalyst", "https://idp.flowcatalyst.test", "fc-app", "fc-secret", "https://app.test/sso/fc/cb");

    OidcManager oidc = new OidcManager(CLOCK).register(fc);
    try (Application app = Application.configure(Env.of(Map.of(
            "APP_ENV", "testing",
            "APP_KEY", "base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(OidcManager.KEY, ctx -> oidc)
        .withMiddleware(m -> m.append(StartSession.INSTANCE))
        .withRouting(r -> {
          r.get("/sso/fc", req -> OidcManager.KEY.get().redirect("flowcatalyst"));
          r.get("/sso/fc/cb", req -> {
            OidcIdentity id = OidcManager.KEY.get().handleCallback("flowcatalyst", req);
            return Response.json(Map.of("sub", id.subject(), "email", id.email()));
          });
        })
        .build()) {
      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://idp.flowcatalyst.test/.well-known/openid-configuration",
          FakeResponse.json(Map.of(
              "issuer", "https://idp.flowcatalyst.test",
              "authorization_endpoint", "https://idp.flowcatalyst.test/authorize",
              "token_endpoint", "https://idp.flowcatalyst.test/token",
              "jwks_uri", "https://idp.flowcatalyst.test/jwks.json")));
      http.respond(
          "https://idp.flowcatalyst.test/jwks.json",
          FakeResponse.json(Map.of("keys", List.of(pqIdpKey.toJwk()))));

      TestClient client = TestClient.of(app);
      var redirect = client.get("/sso/fc");
      redirect.assertStatus(302);
      Map<String, String> query = parseQuery(redirect.header("Location"));
      assertThat(query).containsEntry("code_challenge_method", "S256");

      String pqIdToken = signPq(
          pqIdpKey,
          Map.of(
              "iss", "https://idp.flowcatalyst.test",
              "aud", "fc-app",
              "sub", "fc-user-7",
              "email", "dan@flowcatalyst.test",
              "nonce", query.get("nonce"),
              "exp", NOW.plusSeconds(300).getEpochSecond()));

      http.respond(
          "https://idp.flowcatalyst.test/token",
          FakeResponse.json(Map.of("id_token", pqIdToken, "access_token", "fc-at")));

      client.get("/sso/fc/cb?code=auth-code-1&state=" + query.get("state"))
          .assertOk()
          .assertSee("fc-user-7")
          .assertSee("dan@flowcatalyst.test");

      // OidcFake allows offline B2B testing without mocking discovery/JWKS
      try (OidcFake fake = OidcFake.on(app)) {
        fake.respond(
            "flowcatalyst",
            new OidcIdentity(
                "flowcatalyst", "https://idp.flowcatalyst.test", "fake-sub", "tenant-1",
                "fake@acme.test", "Fake User", Set.of("admin"), Set.of("admin"), Map.of(), "tok", null));
        client.get("/sso/fc/cb?code=ignored&state=ignored")
            .assertOk()
            .assertSee("fake-sub");
      }
    }
  }

  private static String signRs256(KeyPair rsa, String kid, Map<String, Object> claims) throws Exception {
    String h = B64.encodeToString(Json.bytes(Map.of("alg", "RS256", "kid", kid, "typ", "JWT")));
    String p = B64.encodeToString(Json.bytes(claims));
    String input = h + "." + p;
    Signature sig = Signature.getInstance("SHA256withRSA");
    sig.initSign(rsa.getPrivate());
    sig.update(input.getBytes(StandardCharsets.US_ASCII));
    return input + "." + B64.encodeToString(sig.sign());
  }

  private static String signPq(SigningKeyPair kp, Map<String, Object> claims) {
    String h = B64.encodeToString(
        Json.bytes(Map.of("alg", kp.algorithm().id(), "kid", kp.kid(), "typ", "JWT")));
    String p = B64.encodeToString(Json.bytes(claims));
    String input = h + "." + p;
    byte[] sig = kp.sign(input.getBytes(StandardCharsets.US_ASCII));
    return input + "." + B64.encodeToString(sig);
  }

  private static String b64Unsigned(BigInteger n) {
    byte[] raw = n.toByteArray();
    if (raw.length > 1 && raw[0] == 0) {
      byte[] trimmed = new byte[raw.length - 1];
      System.arraycopy(raw, 1, trimmed, 0, trimmed.length);
      return B64.encodeToString(trimmed);
    }
    return B64.encodeToString(raw);
  }

  private static Map<String, String> parseQuery(String url) {
    Map<String, String> map = new LinkedHashMap<>();
    String raw = URI.create(url).getRawQuery();
    if (raw == null) {
      return map;
    }
    for (String pair : raw.split("&")) {
      int idx = pair.indexOf('=');
      if (idx > 0) {
        map.put(
            URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8),
            URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8));
      }
    }
    return map;
  }
}
