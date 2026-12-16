package dev.tarva.oidc;

import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.identity.ApplicationIdentityService;
import dev.tarva.json.Json;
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
import java.security.spec.EdECPoint;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;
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

/// Pure-JDK OpenID Connect ID token verifier supporting `RS256`/`RS384`/`RS512`,
/// `ES256`/`ES384`/`ES512`, RFC 8037 `EdDSA` (`Ed25519`/`Ed448`), and post-quantum `ML-DSA-*` /
/// hybrid JWKS keys, plus OIDC Core `azp` and Entra multi-tenant `tid` allowlist checks.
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
    String[] parts = idToken.split("\\.", -1);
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
    if (alg.isEmpty() || "none".equalsIgnoreCase(alg)) {
      throw new OidcException("unsupported or missing OIDC id_token algorithm");
    }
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
    JsonNode aud = payload.get("aud");
    if (!audienceMatches(aud, config.clientId())) {
      throw new OidcException("OIDC id_token audience does not match client_id");
    }
    verifyAuthorizedParty(aud, payload.get("azp"), config.clientId());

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
        if (n.isString() && clientId.equals(n.asString(""))) {
          return true;
        }
      }
    }
    return false;
  }

  /// Enforces OIDC Core §3.1.3.7: multi-audience tokens MUST include `azp`, and whenever `azp` is
  /// present it MUST equal the relying party's `client_id`.
  private static void verifyAuthorizedParty(
      @Nullable JsonNode aud, @Nullable JsonNode azp, String clientId) {
    boolean multiAudience = aud != null && aud.isArray() && aud.size() > 1;
    boolean hasAzp = azp != null && !azp.isNull();
    if (multiAudience && !hasAzp) {
      throw new OidcException("OIDC id_token with multiple audiences must include 'azp' claim");
    }
    if (hasAzp) {
      String azpValue = azp.isString() ? azp.asString("") : "";
      if (!clientId.equals(azpValue)) {
        throw new OidcException("OIDC id_token 'azp' claim does not match client_id");
      }
    }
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
    if (alg.isEmpty() || "none".equalsIgnoreCase(alg)) {
      return false;
    }
    String jwkAlg = jwk.path("alg").asString("");
    if (!jwkAlg.isEmpty() && !jwkAlg.equals(alg)) {
      return false;
    }
    String use = jwk.path("use").asString("");
    if (!use.isEmpty() && !"sig".equals(use)) {
      return false;
    }
    try {
      if (jwk.hasNonNull("spki")) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (String name : jwk.propertyNames()) {
          map.put(name, jwk.get(name).asString(""));
        }
        SigningKeyPair kp = SigningKeyPair.fromJwk(map);
        if (!kp.algorithm().id().equals(alg)) {
          return false;
        }
        return kp.verify(signingInput, signature);
      }
      String kty = jwk.path("kty").asString("");
      return switch (alg) {
        case "RS256" -> "RSA".equals(kty) && verifyRsa("SHA256withRSA", jwk, signingInput, signature);
        case "RS384" -> "RSA".equals(kty) && verifyRsa("SHA384withRSA", jwk, signingInput, signature);
        case "RS512" -> "RSA".equals(kty) && verifyRsa("SHA512withRSA", jwk, signingInput, signature);
        case "ES256" -> "EC".equals(kty)
            && verifyEc("secp256r1", "P-256", "SHA256withECDSAinP1363Format", jwk, signingInput, signature);
        case "ES384" -> "EC".equals(kty)
            && verifyEc("secp384r1", "P-384", "SHA384withECDSAinP1363Format", jwk, signingInput, signature);
        case "ES512" -> "EC".equals(kty)
            && verifyEc("secp521r1", "P-521", "SHA512withECDSAinP1363Format", jwk, signingInput, signature);
        case "EdDSA" -> "OKP".equals(kty) && verifyEdDsa(jwk, signingInput, signature);
        default -> false;
      };
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return false;
    }
  }

  private static boolean verifyRsa(
      String jcaAlg, JsonNode jwk, byte[] signingInput, byte[] signature)
      throws GeneralSecurityException {
    String nStr = jwk.path("n").asString("");
    String eStr = jwk.path("e").asString("");
    if (nStr.isEmpty() || eStr.isEmpty()) {
      return false;
    }
    BigInteger n = new BigInteger(1, B64_URL.decode(nStr));
    BigInteger e = new BigInteger(1, B64_URL.decode(eStr));
    PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e));
    Signature sig = Signature.getInstance(jcaAlg);
    sig.initVerify(pub);
    sig.update(signingInput);
    return sig.verify(signature);
  }

  private static boolean verifyEc(
      String stdCurve,
      String jwkCurve,
      String jcaAlg,
      JsonNode jwk,
      byte[] signingInput,
      byte[] signature)
      throws GeneralSecurityException {
    String crv = jwk.path("crv").asString("");
    if (!crv.isEmpty() && !jwkCurve.equals(crv)) {
      return false;
    }
    String xStr = jwk.path("x").asString("");
    String yStr = jwk.path("y").asString("");
    if (xStr.isEmpty() || yStr.isEmpty()) {
      return false;
    }
    BigInteger x = new BigInteger(1, B64_URL.decode(xStr));
    BigInteger y = new BigInteger(1, B64_URL.decode(yStr));
    AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
    params.init(new ECGenParameterSpec(stdCurve));
    ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
    PublicKey pub = KeyFactory.getInstance("EC")
        .generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
    Signature sig = Signature.getInstance(jcaAlg);
    sig.initVerify(pub);
    sig.update(signingInput);
    return sig.verify(signature);
  }

  /// Verifies an RFC 8037 `OKP` JWK (`Ed25519` or `Ed448`) by decoding the RFC 8032 little-endian
  /// `x` coordinate into a JDK [EdECPublicKeySpec].
  private static boolean verifyEdDsa(JsonNode jwk, byte[] signingInput, byte[] signature)
      throws GeneralSecurityException {
    String crv = jwk.path("crv").asString("");
    String xStr = jwk.path("x").asString("");
    if (xStr.isEmpty()) {
      return false;
    }
    NamedParameterSpec paramSpec;
    String jcaAlg;
    int expectedLen;
    if ("Ed25519".equals(crv)) {
      paramSpec = NamedParameterSpec.ED25519;
      jcaAlg = "Ed25519";
      expectedLen = 32;
    } else if ("Ed448".equals(crv)) {
      paramSpec = NamedParameterSpec.ED448;
      jcaAlg = "Ed448";
      expectedLen = 57;
    } else {
      return false;
    }
    byte[] raw = B64_URL.decode(xStr);
    if (raw.length != expectedLen) {
      return false;
    }
    boolean xOdd = (raw[raw.length - 1] & 0x80) != 0;
    byte[] bigEndian = new byte[raw.length];
    for (int i = 0; i < raw.length; i++) {
      bigEndian[i] = raw[raw.length - 1 - i];
    }
    bigEndian[0] = (byte) (bigEndian[0] & 0x7F);
    BigInteger y = new BigInteger(1, bigEndian);
    PublicKey pub = KeyFactory.getInstance(jcaAlg)
        .generatePublic(new EdECPublicKeySpec(paramSpec, new EdECPoint(xOdd, y)));
    Signature sig = Signature.getInstance(jcaAlg);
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
