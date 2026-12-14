package dev.seroni.crypto.pq;

import dev.seroni.ValueBased;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A signing keypair (or public verification key) for classical (`Ed25519`), post-quantum
/// (`ML-DSA-44`/`65`/`87`), or hybrid (`Ed25519+ML-DSA-65`) signatures.
@ValueBased
public record SigningKeyPair(
    String kid,
    SigningAlgorithm algorithm,
    PublicKey primaryPublic,
    @Nullable PrivateKey primaryPrivate,
    @Nullable PublicKey pqPublic,
    @Nullable PrivateKey pqPrivate,
    Instant createdAt) {

  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder B64_URL_DEC = Base64.getUrlDecoder();

  /// Generates a fresh keypair for `algorithm` using JDK 27's standard JCA providers.
  public static SigningKeyPair generate(
      String kid, SigningAlgorithm algorithm, InstantSource clock) {
    try {
      KeyPair primary = KeyPairGenerator.getInstance(algorithm.primaryJca()).generateKeyPair();
      KeyPair pq = algorithm.isHybrid()
          ? KeyPairGenerator.getInstance(algorithm.pqJca()).generateKeyPair()
          : null;
      return new SigningKeyPair(
          kid,
          algorithm,
          primary.getPublic(),
          primary.getPrivate(),
          pq == null ? null : pq.getPublic(),
          pq == null ? null : pq.getPrivate(),
          clock.instant());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("failed generating " + algorithm.id() + " keypair", e);
    }
  }

  /// Returns a copy stripped of private key material for safe distribution or verification.
  public SigningKeyPair publicOnly() {
    return new SigningKeyPair(kid, algorithm, primaryPublic, null, pqPublic, null, createdAt);
  }

  public boolean canSign() {
    return primaryPrivate != null && (!algorithm.isHybrid() || pqPrivate != null);
  }

  /// Signs `payload`. For hybrid algorithms, packs `[4-byte primaryLen][primarySig][pqSig]`.
  public byte[] sign(byte[] payload) {
    if (!canSign()) {
      throw new IllegalStateException("signing key '" + kid + "' has no private key");
    }
    try {
      byte[] primarySig = signSingle(algorithm.primaryJca(), primaryPrivate, payload);
      if (!algorithm.isHybrid()) {
        return primarySig;
      }
      byte[] pqSig = signSingle(algorithm.pqJca(), pqPrivate, payload);
      ByteBuffer buf = ByteBuffer.allocate(4 + primarySig.length + pqSig.length);
      buf.putInt(primarySig.length);
      buf.put(primarySig);
      buf.put(pqSig);
      return buf.array();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("signing failed for key '" + kid + "'", e);
    }
  }

  /// Verifies `signature` over `payload`. For hybrid algorithms, BOTH classical and PQ signatures
  /// must verify.
  public boolean verify(byte[] payload, byte[] signature) {
    try {
      if (!algorithm.isHybrid()) {
        return verifySingle(algorithm.primaryJca(), primaryPublic, payload, signature);
      }
      if (signature.length < 4 || pqPublic == null) {
        return false;
      }
      ByteBuffer buf = ByteBuffer.wrap(signature);
      int primaryLen = buf.getInt();
      if (primaryLen <= 0 || primaryLen > buf.remaining()) {
        return false;
      }
      byte[] primarySig = new byte[primaryLen];
      buf.get(primarySig);
      byte[] pqSig = new byte[buf.remaining()];
      buf.get(pqSig);
      return verifySingle(algorithm.primaryJca(), primaryPublic, payload, primarySig)
          && verifySingle(algorithm.pqJca(), pqPublic, payload, pqSig);
    } catch (GeneralSecurityException e) {
      return false;
    }
  }

  /// Exports public key material as a JSON Web Key map (for `/.well-known/jwks.json` or offline
  /// export verification). Never includes private keys.
  public Map<String, Object> toJwk() {
    Map<String, Object> jwk = new LinkedHashMap<>();
    jwk.put("kty", algorithm == SigningAlgorithm.ED25519 ? "OKP" : "PQC");
    jwk.put("use", "sig");
    jwk.put("kid", kid);
    jwk.put("alg", algorithm.id());
    jwk.put("spki", B64_URL.encodeToString(primaryPublic.getEncoded()));
    if (algorithm.isHybrid() && pqPublic != null) {
      jwk.put("pq_spki", B64_URL.encodeToString(pqPublic.getEncoded()));
    }
    return jwk;
  }

  /// Reconstructs a verify-only [SigningKeyPair] from a JWK map emitted by [#toJwk()].
  public static SigningKeyPair fromJwk(Map<String, ?> jwk) {
    String kid = String.valueOf(jwk.get("kid"));
    SigningAlgorithm alg = SigningAlgorithm.fromId(String.valueOf(jwk.get("alg")));
    String spki = String.valueOf(jwk.get("spki"));
    try {
      PublicKey primary = decodePublic(alg.primaryJca(), spki);
      PublicKey pq = null;
      if (alg.isHybrid()) {
        Object pqSpki = jwk.get("pq_spki");
        if (pqSpki == null) {
          throw new IllegalArgumentException("hybrid JWK '" + kid + "' missing pq_spki");
        }
        pq = decodePublic(alg.pqJca(), String.valueOf(pqSpki));
      }
      return new SigningKeyPair(kid, alg, primary, null, pq, null, Instant.EPOCH);
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("invalid JWK '" + kid + "': " + e.getMessage(), e);
    }
  }

  private static PublicKey decodePublic(String jcaAlg, String base64Url)
      throws GeneralSecurityException {
    byte[] der = B64_URL_DEC.decode(base64Url);
    String factoryAlg = jcaAlg.startsWith("ML-DSA") ? "ML-DSA" : jcaAlg;
    return KeyFactory.getInstance(factoryAlg).generatePublic(new X509EncodedKeySpec(der));
  }

  private static byte[] signSingle(String jcaAlg, @Nullable PrivateKey key, byte[] payload)
      throws GeneralSecurityException {
    if (key == null) {
      throw new IllegalStateException("private key missing");
    }
    Signature sig = Signature.getInstance(jcaAlg);
    sig.initSign(key);
    sig.update(payload);
    return sig.sign();
  }

  private static boolean verifySingle(
      String jcaAlg, PublicKey key, byte[] payload, byte[] signature)
      throws GeneralSecurityException {
    Signature sig = Signature.getInstance(jcaAlg);
    sig.initVerify(key);
    sig.update(payload);
    return sig.verify(signature);
  }
}
