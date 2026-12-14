package dev.seroni.passport;

import dev.seroni.crypto.pq.SigningAlgorithm;
import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.crypto.pq.SigningKeyRing;
import dev.seroni.identity.PrincipalType;
import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/// Compact JWS token signer and verifier supporting classical (`Ed25519`), post-quantum
/// (`ML-DSA-44`/`65`/`87`), and hybrid (`Ed25519+ML-DSA-65`) algorithms with strict `alg`/`kid`
/// pinning.
public final class PassportTokenCodec {

  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder B64_URL_DEC = Base64.getUrlDecoder();

  private PassportTokenCodec() {}

  public static String sign(SigningKeyPair key, PassportClaims claims) {
    Map<String, Object> header = new LinkedHashMap<>();
    header.put("typ", "at+jwt");
    header.put("alg", key.algorithm().id());
    header.put("kid", key.kid());

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("jti", claims.jti());
    payload.put("iss", claims.issuer());
    payload.put("sub", claims.subject());
    payload.put("pty", claims.principalType().name());
    if (claims.tenantId() != null) {
      payload.put("tid", claims.tenantId());
    }
    if (claims.clientId() != null) {
      payload.put("cid", claims.clientId());
    }
    if (!claims.audience().isEmpty()) {
      payload.put("aud", claims.audience());
    }
    payload.put("scp", List.copyOf(claims.scopes()));
    if (!claims.roles().isEmpty()) {
      payload.put("roles", List.copyOf(claims.roles()));
    }
    payload.put("iat", claims.issuedAt().getEpochSecond());
    payload.put("exp", claims.expiresAt().getEpochSecond());
    if (!claims.extra().isEmpty()) {
      payload.put("ext", claims.extra());
    }

    String encHeader = B64_URL.encodeToString(Json.bytes(header));
    String encPayload = B64_URL.encodeToString(Json.bytes(payload));
    String signingInput = encHeader + "." + encPayload;
    byte[] sig = key.sign(signingInput.getBytes(StandardCharsets.UTF_8));
    return signingInput + "." + B64_URL.encodeToString(sig);
  }

  public static PassportClaims verify(
      SigningKeyRing keys, String expectedIssuer, String token, InstantSource clock) {
    String[] parts = token.split("\\.");
    if (parts.length != 3) {
      throw new PassportException("malformed access token");
    }
    JsonNode header;
    JsonNode payload;
    byte[] signature;
    try {
      header = Json.tree(B64_URL_DEC.decode(parts[0]));
      payload = Json.tree(B64_URL_DEC.decode(parts[1]));
      signature = B64_URL_DEC.decode(parts[2]);
    } catch (Exception e) {
      throw new PassportException("invalid access token encoding");
    }

    String kid = header.path("kid").asString("");
    String alg = header.path("alg").asString("");
    SigningKeyPair key = keys.find(kid);
    if (key == null) {
      throw new PassportException("unknown signing key '" + kid + "'");
    }
    // Strict algorithm pinning prevents alg-confusion attacks.
    if (!key.algorithm().id().equals(alg)) {
      throw new PassportException("token algorithm mismatch");
    }
    SigningAlgorithm.fromId(alg);

    byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8);
    if (!key.verify(signingInput, signature)) {
      throw new PassportException("invalid access token signature");
    }

    String iss = payload.path("iss").asString("");
    if (!expectedIssuer.equals(iss)) {
      throw new PassportException("unexpected token issuer");
    }
    Instant exp = Instant.ofEpochSecond(payload.path("exp").asLong(0));
    if (!exp.isAfter(clock.instant())) {
      throw new PassportException("access token has expired");
    }

    Instant iat = Instant.ofEpochSecond(payload.path("iat").asLong(0));
    PrincipalType ptype = PrincipalType.valueOf(payload.path("pty").asString("CUSTOMER"));
    String tenantId = payload.hasNonNull("tid") ? payload.get("tid").asString("") : null;
    String clientId = payload.hasNonNull("cid") ? payload.get("cid").asString("") : null;

    List<String> aud = new ArrayList<>();
    for (JsonNode n : payload.path("aud")) {
      aud.add(n.asString(""));
    }
    Set<String> scopes = new LinkedHashSet<>();
    for (JsonNode n : payload.path("scp")) {
      scopes.add(n.asString(""));
    }
    Set<String> roles = new LinkedHashSet<>();
    for (JsonNode n : payload.path("roles")) {
      roles.add(n.asString(""));
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    JsonNode extNode = payload.get("ext");
    if (extNode != null && extNode.isObject()) {
      for (String k : extNode.propertyNames()) {
        extra.put(k, extNode.get(k).asString(""));
      }
    }

    return new PassportClaims(
        payload.path("jti").asString(""),
        iss,
        payload.path("sub").asString(""),
        ptype,
        tenantId,
        clientId,
        aud,
        scopes,
        roles,
        iat,
        exp,
        extra);
  }
}
