package dev.tarva.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.httpclient.FakeResponse;
import dev.tarva.httpclient.HttpFake;
import dev.tarva.identity.WorkforcePrincipal;
import dev.tarva.json.Json;
import dev.tarva.session.SessionManager;
import dev.tarva.session.StartSession;
import dev.tarva.testing.TestClient;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.EdECPoint;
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

      TestClient client = TestClient.of(app).withHeader("Host", "app.test");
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

  @Test
  void oidcRedirectsSecondaryHostSupportsConcurrentAttemptsPreservesStateOnMismatchAndExpiresOldStates() {
    SigningKeyPair pqIdpKey = SigningKeyPair.generate("fc-pq-2", SigningAlgorithm.ML_DSA_65, CLOCK);
    OidcProviderConfig fc = OidcProviderConfig.generic(
        "flowcatalyst", "https://idp.flowcatalyst.test", "fc-app", "fc-secret", "https://app.test/sso/fc/cb");

    var mutableNow = new java.util.concurrent.atomic.AtomicReference<>(NOW);
    InstantSource clock = mutableNow::get;
    OidcManager oidc = new OidcManager(clock).register(fc);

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
            try {
              OidcIdentity id = OidcManager.KEY.get().handleCallback("flowcatalyst", req);
              return Response.json(Map.of("sub", id.subject(), "email", id.email()));
            } catch (OidcException e) {
              return Response.json(401, Map.of("error_code", String.valueOf(e.errorCode()), "message", e.getMessage()));
            }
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

      // 1. Secondary host bounces to canonical callback host before creating state
      TestClient secondaryClient = TestClient.of(app).withHeader("Host", "secondary.test");
      var bounce = secondaryClient.get("/sso/fc?returnTo=%2Forders");
      bounce.assertStatus(302);
      assertThat(bounce.header("Location")).isEqualTo("https://app.test/sso/fc?returnTo=%2Forders");
      assertThat(bounce.header("Cache-Control")).isEqualTo("no-store");

      // 2. Concurrent attempts in two tabs both stay valid
      TestClient client = TestClient.of(app).withHeader("Host", "app.test");
      var attempt1 = client.get("/sso/fc");
      attempt1.assertStatus(302);
      Map<String, String> q1 = parseQuery(attempt1.header("Location"));

      var attempt2 = client.get("/sso/fc");
      attempt2.assertStatus(302);
      Map<String, String> q2 = parseQuery(attempt2.header("Location"));
      assertThat(q2.get("state")).isNotEqualTo(q1.get("state"));

      // 3. Stale/foreign state fails with state_mismatch WITHOUT consuming attempt1 or attempt2
      client.get("/sso/fc/cb?code=bogus&state=foreign-state")
          .assertStatus(401)
          .assertSee("\"error_code\":\"state_mismatch\"");

      // Attempt 1 still succeeds!
      String idToken1 = signPq(
          pqIdpKey,
          Map.of(
              "iss", "https://idp.flowcatalyst.test",
              "aud", "fc-app",
              "sub", "user-tab-1",
              "email", "tab1@flowcatalyst.test",
              "nonce", q1.get("nonce"),
              "exp", NOW.plusSeconds(300).getEpochSecond()));
      http.respond(
          "https://idp.flowcatalyst.test/token",
          FakeResponse.json(Map.of("id_token", idToken1, "access_token", "at-1")));

      client.get("/sso/fc/cb?code=code-1&state=" + q1.get("state"))
          .assertOk()
          .assertSee("user-tab-1");

      // 4. Advance clock past 15m TTL: attempt 2 fails with session_expired
      mutableNow.set(NOW.plusSeconds(901));
      client.get("/sso/fc/cb?code=code-2&state=" + q2.get("state"))
          .assertStatus(401)
          .assertSee("\"error_code\":\"session_expired\"");
    }
  }

  @Test
  void verifiesStandardRfc8037Ed25519JwkAndAdditionalRsaAndEcAlgorithms() throws Exception {
    OidcProviderConfig cfg = OidcProviderConfig.generic(
        "acme", "https://idp.acme.test", "client-123", "secret", "https://app.test/cb");

    // 1. Standard RFC 8037 OKP Ed25519 JWK round-trip with real JDK Ed25519 KeyPairGenerator
    KeyPair edPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    EdECPublicKey edPub = (EdECPublicKey) edPair.getPublic();
    byte[] rawEd32 = encodeEd25519Point(edPub.getPoint());
    byte[] spki = edPub.getEncoded();
    assertThat(spki).hasSize(44);
    byte[] spkiTail = new byte[32];
    System.arraycopy(spki, 12, spkiTail, 0, 32);
    assertThat(rawEd32).isEqualTo(spkiTail);

    JsonNode edJwks = Json.tree(Json.bytes(Map.of(
        "keys",
        List.of(Map.of(
            "kty", "OKP",
            "crv", "Ed25519",
            "kid", "ed-1",
            "alg", "EdDSA",
            "x", B64.encodeToString(rawEd32))))));
    String edToken = signJwt(
        "EdDSA",
        "ed-1",
        "Ed25519",
        edPair,
        Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "ed-user",
            "email", "ed@acme.test",
            "exp", NOW.plusSeconds(300).getEpochSecond()));
    OidcIdentity edIdentity = OidcJwksVerifier.verifyIdToken(
        cfg, "https://idp.acme.test", null, edToken, "at", edJwks, CLOCK);
    assertThat(edIdentity.subject()).isEqualTo("ed-user");

    // 2. RS384 & RS512
    KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
    rsaGen.initialize(2048);
    KeyPair rsa = rsaGen.generateKeyPair();
    RSAPublicKey rsaPub = (RSAPublicKey) rsa.getPublic();
    JsonNode rs384Jwks = Json.tree(Json.bytes(Map.of(
        "keys",
        List.of(Map.of(
            "kty", "RSA",
            "kid", "rsa-384",
            "alg", "RS384",
            "n", b64Unsigned(rsaPub.getModulus()),
            "e", b64Unsigned(rsaPub.getPublicExponent()))))));
    String rs384Token = signJwt(
        "RS384",
        "rsa-384",
        "SHA384withRSA",
        rsa,
        Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "rsa384-user",
            "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThat(OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, rs384Token, "at", rs384Jwks, CLOCK).subject())
        .isEqualTo("rsa384-user");

    JsonNode rs512Jwks = Json.tree(Json.bytes(Map.of(
        "keys",
        List.of(Map.of(
            "kty", "RSA",
            "kid", "rsa-512",
            "alg", "RS512",
            "n", b64Unsigned(rsaPub.getModulus()),
            "e", b64Unsigned(rsaPub.getPublicExponent()))))));
    String rs512Token = signJwt(
        "RS512",
        "rsa-512",
        "SHA512withRSA",
        rsa,
        Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "rsa512-user",
            "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThat(OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, rs512Token, "at", rs512Jwks, CLOCK).subject())
        .isEqualTo("rsa512-user");

    // 3. ES256, ES384, ES512
    assertEcRoundTrip(cfg, "secp256r1", "P-256", "ES256", "SHA256withECDSAinP1363Format", "ec-256");
    assertEcRoundTrip(cfg, "secp384r1", "P-384", "ES384", "SHA384withECDSAinP1363Format", "ec-384");
    assertEcRoundTrip(cfg, "secp521r1", "P-521", "ES512", "SHA512withECDSAinP1363Format", "ec-512");
  }

  @Test
  void rejectsInvalidClaimsAzpAlgNoneTamperedSignaturesAndAlgMismatch() throws Exception {
    KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
    kpg.initialize(2048);
    KeyPair rsa = kpg.generateKeyPair();
    RSAPublicKey pub = (RSAPublicKey) rsa.getPublic();
    JsonNode jwks = Json.tree(Json.bytes(Map.of(
        "keys",
        List.of(Map.of(
            "kty", "RSA",
            "kid", "k1",
            "alg", "RS256",
            "n", b64Unsigned(pub.getModulus()),
            "e", b64Unsigned(pub.getPublicExponent()))))));
    OidcProviderConfig cfg = OidcProviderConfig.generic(
        "acme", "https://idp.acme.test", "client-123", "secret", "https://app.test/cb");

    // Expired exp (beyond 60s skew)
    String expired = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", "client-123",
        "sub", "u1",
        "exp", NOW.minusSeconds(120).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, expired, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("expired");

    // Wrong aud
    String wrongAud = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", "other-client",
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, wrongAud, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("audience");

    // Multi-aud with valid azp succeeds
    String multiAudValidAzp = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", List.of("client-123", "partner-api"),
        "azp", "client-123",
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThat(OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, multiAudValidAzp, "at", jwks, CLOCK).subject())
        .isEqualTo("u1");

    // Multi-aud missing azp is rejected (OIDC Core §3.1.3.7)
    String multiAudNoAzp = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", List.of("client-123", "partner-api"),
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, multiAudNoAzp, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("azp");

    // Multi-aud with wrong azp is rejected
    String multiAudWrongAzp = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", List.of("client-123", "partner-api"),
        "azp", "partner-api",
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, multiAudWrongAzp, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("azp");

    // Single-aud with wrong azp is also rejected
    String singleAudWrongAzp = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", "client-123",
        "azp", "other-client",
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, singleAudWrongAzp, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("azp");

    // Wrong iss
    String wrongIss = signRs256(rsa, "k1", Map.of(
        "iss", "https://evil.test",
        "aud", "client-123",
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, wrongIss, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("issuer");

    // alg: none is rejected
    String algNone = B64.encodeToString(Json.bytes(Map.of("alg", "none", "kid", "k1", "typ", "JWT")))
        + "."
        + B64.encodeToString(Json.bytes(Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "u1",
            "exp", NOW.plusSeconds(300).getEpochSecond())))
        + ".";
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, algNone, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("algorithm");

    // Tampered signature
    String valid = signRs256(rsa, "k1", Map.of(
        "iss", "https://idp.acme.test",
        "aud", "client-123",
        "sub", "u1",
        "exp", NOW.plusSeconds(300).getEpochSecond()));
    String tampered = valid.substring(0, valid.length() - 2)
        + (valid.endsWith("AA") ? "BB" : "AA");
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, tampered, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("signature");

    // JWK alg mismatch on standard RSA key (JWK declares RS256, header claims RS384)
    String rs384AgainstRs256Jwk = signJwt(
        "RS384",
        "k1",
        "SHA384withRSA",
        rsa,
        Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "u1",
            "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, rs384AgainstRs256Jwk, "at", jwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("signature");

    // JWK alg mismatch on custom SPKI key (JWK declares ML-DSA-65, header claims EdDSA)
    SigningKeyPair pqKey = SigningKeyPair.generate("pq-1", SigningAlgorithm.ML_DSA_65, CLOCK);
    JsonNode pqJwks = Json.tree(Json.bytes(Map.of("keys", List.of(pqKey.toJwk()))));
    String headerMismatchPq = B64.encodeToString(Json.bytes(Map.of("alg", "EdDSA", "kid", "pq-1", "typ", "JWT")))
        + "."
        + B64.encodeToString(Json.bytes(Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "u1",
            "exp", NOW.plusSeconds(300).getEpochSecond())));
    String mismatchPqToken = headerMismatchPq + "."
        + B64.encodeToString(pqKey.sign(headerMismatchPq.getBytes(StandardCharsets.US_ASCII)));
    assertThatThrownBy(() -> OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, mismatchPqToken, "at", pqJwks, CLOCK))
        .isInstanceOf(OidcException.class)
        .hasMessageContaining("signature");
  }

  private static void assertEcRoundTrip(
      OidcProviderConfig cfg,
      String stdCurve,
      String jwkCurve,
      String jwtAlg,
      String jcaSigAlg,
      String kid)
      throws Exception {
    KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
    kpg.initialize(new ECGenParameterSpec(stdCurve));
    KeyPair kp = kpg.generateKeyPair();
    ECPublicKey pub = (ECPublicKey) kp.getPublic();
    JsonNode jwks = Json.tree(Json.bytes(Map.of(
        "keys",
        List.of(Map.of(
            "kty", "EC",
            "crv", jwkCurve,
            "kid", kid,
            "alg", jwtAlg,
            "x", b64Unsigned(pub.getW().getAffineX()),
            "y", b64Unsigned(pub.getW().getAffineY()))))));
    String token = signJwt(
        jwtAlg,
        kid,
        jcaSigAlg,
        kp,
        Map.of(
            "iss", "https://idp.acme.test",
            "aud", "client-123",
            "sub", "user-" + jwtAlg,
            "exp", NOW.plusSeconds(300).getEpochSecond()));
    assertThat(OidcJwksVerifier.verifyIdToken(
            cfg, "https://idp.acme.test", null, token, "at", jwks, CLOCK).subject())
        .isEqualTo("user-" + jwtAlg);
  }

  private static String signJwt(
      String jwtAlg, String kid, String jcaSigAlg, KeyPair kp, Map<String, Object> claims)
      throws Exception {
    String h = B64.encodeToString(Json.bytes(Map.of("alg", jwtAlg, "kid", kid, "typ", "JWT")));
    String p = B64.encodeToString(Json.bytes(claims));
    String input = h + "." + p;
    Signature sig = Signature.getInstance(jcaSigAlg);
    sig.initSign(kp.getPrivate());
    sig.update(input.getBytes(StandardCharsets.US_ASCII));
    return input + "." + B64.encodeToString(sig.sign());
  }

  private static byte[] encodeEd25519Point(EdECPoint point) {
    byte[] rawY = point.getY().toByteArray();
    byte[] be = new byte[32];
    int srcOffset = rawY.length > 32 ? rawY.length - 32 : 0;
    int copyLen = Math.min(rawY.length, 32);
    System.arraycopy(rawY, srcOffset, be, 32 - copyLen, copyLen);
    byte[] le = new byte[32];
    for (int i = 0; i < 32; i++) {
      le[i] = be[31 - i];
    }
    if (point.isXOdd()) {
      le[31] = (byte) (le[31] | 0x80);
    }
    return le;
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
