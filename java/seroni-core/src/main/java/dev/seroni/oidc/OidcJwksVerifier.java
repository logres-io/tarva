package dev.seroni.oidc;

import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.identity.ApplicationIdentityService;
import dev.seroni.json.Json;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/// Pure-JDK OpenID Connect ID token verifier supporting `RS256`, `ES256`, `EdDSA`, and
/// post-quantum `ML-DSA-*` / hybrid JWKS keys, plus Entra multi-tenant `tid` allowlist checks.
public final class OidcJwksVerifier {

  private static final Base64.Decoder B64_URL = Base64.getUrlDecoder();
  private static final long CLOCK_SKEW_SECONDS = 60L;

  private OidcJwksVerifier() {}

  public static OidcIdentity verifyIdToken(
      OidcProviderConfig config,
      String expectedIssuer,
      @Nullable String expectedNonce,
      String idToken,
      String accessToken,
      JsonNode jwks,
      InstantSource clock) {
    String[] parts = idToken.split("\\.");
    if (parts.length != 3) {
      throw new OidcException("malformed OIDC id_token");
    }
    JsonNode header;
    JsonNode payload;
    byte[] signature;
    try {
      header = Json.tree(B64_URL.decode(parts[0]));
      payload = Json.tree(B64_URL.decode(parts[1]));
      signature = B64_URL.decode(parts[2]);
    } catch (Exception e) {
      throw new OidcException("invalid OIDC id_token encoding");
    }

    String alg = header.path("alg").asString("");
    String kid = header.path("kid").asString("");
    JsonNode jwk = findJwk(jwks, kid);
    if (jwk == null) {
      throw new OidcException("no matching JWK found for kid '" + kid + "'");
    }

    byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8);
    if (!verifySignature(alg, jwk, signingInput, signature)) {
      throw new OidcException("OIDC id_token signature verification failed");
    }

    String iss = payload.path("iss").asString("");
    String tid = payload.hasNonNull("tid") ? payload.get("tid").asString("") : null;
    if (!issuerMatches(expectedIssuer, iss, tid)) {
      throw new OidcException("OIDC id_token issuer mismatch: " + iss);
    }
    if (!config.allowedTenantIds().isEmpty()) {
      if (tid == null || !config.allowedTenantIds().contains(tid)) {
        throw new OidcException("OIDC tenant '" + tid + "' is not in allowedTenantIds");
      }
    }
    if (!audienceMatches(payload.get("aud"), config.clientId())) {
      throw new OidcException("OIDC id_token audience does not match client_id");
    }

    Instant now = clock.instant();
    long exp = payload.path("exp").asLong(0);
    if (exp == 0 || Instant.ofEpochSecond(exp + CLOCK_SKEW_SECONDS).isBefore(now)) {
      throw new OidcException("OIDC id_token has expired");
    }
    long nbf = payload.path("nbf").asLong(0);
    if (nbf > 0 && Instant.ofEpochSecond(nbf - CLOCK_SKEW_SECONDS).isAfter(now)) {
      throw new OidcException("OIDC id_token is not yet valid");
    }
    if (expectedNonce != null && !expectedNonce.isEmpty()) {
      String actualNonce = payload.path("nonce").asString("");
      if (!ApplicationIdentityService.constantTimeEquals(expectedNonce, actualNonce)) {
        throw new OidcException("OIDC id_token nonce mismatch");
      }
    }

    String sub = payload.path("sub").asString("");
    if (sub.isEmpty()) {
      throw new OidcException("OIDC id_token missing 'sub' claim");
    }
    String email = firstNonEmpty(
        payload.path("email").asString(""),
        payload.path("preferred_username").asString(""),
        payload.path("upn").asString(""));
    String name = payload.hasNonNull("name") ? payload.get("name").asString("") : null;

    Set<String> rawRoles = new LinkedHashSet<>();
    collectClaimList(payload.get("roles"), rawRoles);
    collectClaimList(payload.get("groups"), rawRoles);

    Set<String> mappedRoles = new LinkedHashSet<>();
    for (String r : rawRoles) {
      String mapped = config.roleMapping().get(r);
      if (mapped != null) {
        mappedRoles.add(mapped);
      }
    }

    Map<String, String> claims = new LinkedHashMap<>();
    for (String key : payload.propertyNames()) {
      JsonNode val = payload.get(key);
      if (val != null && val.isValueNode()) {
        claims.put(key, val.asString(""));
      }
    }

    return new OidcIdentity(
        config.code(), iss, sub, tid, email, name, rawRoles, mappedRoles, claims, accessToken, idToken);
  }

  private static boolean issuerMatches(String expected, String actual, @Nullable String tid) {
    if (expected.equals(actual)) {
      return true;
    }
    // Microsoft Entra multi-tenant discovery uses `{tenantid}` or `organizations`.
    if (tid != null && !tid.isEmpty()) {
      if (expected.replace("{tenantid}", tid).equals(actual)) {
        return true;
      }
      if (expected.replace("/organizations/", "/" + tid + "/").equals(actual)) {
        return true;
      }
      if (expected.replace("/common/", "/" + tid + "/").equals(actual)) {
        return true;
      }
    }
    return false;
  }

  private static boolean audienceMatches(@Nullable JsonNode aud, String clientId) {
    if (aud == null || aud.isNull()) {
      return false;
    }
    if (aud.isString()) {
      return clientId.equals(aud.asString(""));
    }
    if (aud.isArray()) {
      for (JsonNode n : aud) {
        if (clientId.equals(n.asString(""))) {
          return true;
        }
      }
    }
    return false;
  }

  private static @Nullable JsonNode findJwk(JsonNode jwks, String kid) {
    JsonNode keys = jwks.path("keys");
    if (!keys.isArray()) {
      return null;
    }
    for (JsonNode k : keys) {
      if (kid.isEmpty() || kid.equals(k.path("kid").asString(""))) {
        return k;
      }
    }
    return null;
  }

  private static boolean verifySignature(
      String alg, JsonNode jwk, byte[] signingInput, byte[] signature) {
    try {
      if (jwk.hasNonNull("spki")) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (String name : jwk.propertyNames()) {
          map.put(name, jwk.get(name).asString(""));
        }
        return SigningKeyPair.fromJwk(map).verify(signingInput, signature);
      }
      String kty = jwk.path("kty").asString("");
      return switch (alg) {
        case "RS256" -> verifyRsa("SHA256withRSA", jwk, signingInput, signature);
        case "ES256" -> "EC".equals(kty) && verifyEs256(jwk, signingInput, signature);
        default -> false;
      };
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return false;
    }
  }

  private static boolean verifyRsa(
      String jcaAlg, JsonNode jwk, byte[] signingInput, byte[] signature)
      throws GeneralSecurityException {
    BigInteger n = new BigInteger(1, B64_URL.decode(jwk.path("n").asString("")));
    BigInteger e = new BigInteger(1, B64_URL.decode(jwk.path("e").asString("")));
    PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e));
    Signature sig = Signature.getInstance(jcaAlg);
    sig.initVerify(pub);
    sig.update(signingInput);
    return sig.verify(signature);
  }

  private static boolean verifyEs256(JsonNode jwk, byte[] signingInput, byte[] signature)
      throws GeneralSecurityException {
    BigInteger x = new BigInteger(1, B64_URL.decode(jwk.path("x").asString("")));
    BigInteger y = new BigInteger(1, B64_URL.decode(jwk.path("y").asString("")));
    AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
    params.init(new ECGenParameterSpec("secp256r1"));
    ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
    PublicKey pub = KeyFactory.getInstance("EC")
        .generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
    Signature sig = Signature.getInstance("SHA256withECDSAinP1363Format");
    sig.initVerify(pub);
    sig.update(signingInput);
    return sig.verify(signature);
  }

  private static void collectClaimList(@Nullable JsonNode node, Set<String> target) {
    if (node != null && node.isArray()) {
      for (JsonNode n : node) {
        String s = n.asString("");
        if (!s.isEmpty()) {
          target.add(s);
        }
      }
    }
  }

  private static String firstNonEmpty(String... values) {
    for (String v : values) {
      if (!v.isEmpty()) {
        return v;
      }
    }
    return "";
  }
}
