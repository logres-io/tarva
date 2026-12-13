package dev.seroni.crypto.pq;

import dev.seroni.ValueBased;
import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Cipher;
import javax.crypto.KEM;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/// Quantum-resistant encrypted envelope combining JDK 27's NIST FIPS 203 `ML-KEM` key
/// encapsulation with `AES-256-GCM` authenticated content encryption.
@ValueBased
public record PqEnvelope(
    String format,
    String kid,
    String kemAlgorithm,
    String contentAlgorithm,
    String encapsulation,
    String iv,
    String ciphertext,
    Map<String, String> metadata) {

  public static final String FORMAT = "seroni-pq-envelope/v1";
  private static final String CONTENT_ALG = "AES-256-GCM";
  private static final int GCM_TAG_BITS = 128;
  private static final int IV_BYTES = 12;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder B64_URL_DEC = Base64.getUrlDecoder();

  public PqEnvelope {
    metadata = Map.copyOf(metadata);
  }

  /// Seals `plaintext` to `recipient`'s ML-KEM public key with AAD binding over header & metadata.
  public static PqEnvelope seal(
      PqKeyPair recipient, byte[] plaintext, Map<String, String> metadata) {
    try {
      KEM kem = KEM.getInstance(recipient.algorithm().jcaName());
      KEM.Encapsulator encapsulator = kem.newEncapsulator(recipient.publicKey());
      KEM.Encapsulated encapsulated = encapsulator.encapsulate(0, 32, "AES");
      SecretKey aesKey = encapsulated.key();

      byte[] ivBytes = new byte[IV_BYTES];
      RANDOM.nextBytes(ivBytes);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, ivBytes));
      cipher.updateAAD(aad(FORMAT, recipient.kid(), recipient.algorithm().jcaName(), metadata));
      byte[] ct = cipher.doFinal(plaintext);

      return new PqEnvelope(
          FORMAT,
          recipient.kid(),
          recipient.algorithm().jcaName(),
          CONTENT_ALG,
          B64_URL.encodeToString(encapsulated.encapsulation()),
          B64_URL.encodeToString(ivBytes),
          B64_URL.encodeToString(ct),
          metadata);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("failed sealing ML-KEM envelope", e);
    }
  }

  /// Decrypts and authenticates this envelope using `recipient`'s ML-KEM private key.
  public byte[] open(PqKeyPair recipient) {
    if (!FORMAT.equals(format)) {
      throw new IllegalArgumentException("unsupported PQ envelope format: " + format);
    }
    if (recipient.privateKey() == null) {
      throw new IllegalArgumentException("recipient keypair has no private key");
    }
    if (!recipient.kid().equals(kid)) {
      throw new IllegalArgumentException(
          "envelope kid '" + kid + "' does not match key '" + recipient.kid() + "'");
    }
    try {
      KEM kem = KEM.getInstance(recipient.algorithm().jcaName());
      KEM.Decapsulator decapsulator = kem.newDecapsulator(recipient.privateKey());
      SecretKey aesKey = decapsulator.decapsulate(B64_URL_DEC.decode(encapsulation), 0, 32, "AES");

      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.DECRYPT_MODE,
          aesKey,
          new GCMParameterSpec(GCM_TAG_BITS, B64_URL_DEC.decode(iv)));
      cipher.updateAAD(aad(format, kid, kemAlgorithm, metadata));
      return cipher.doFinal(B64_URL_DEC.decode(ciphertext));
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("failed opening PQ envelope: " + e.getMessage(), e);
    }
  }

  public byte[] toJsonBytes() {
    return Json.bytes(this);
  }

  public static PqEnvelope fromJson(byte[] json) {
    return Json.read(json, PqEnvelope.class);
  }

  private static byte[] aad(
      String format, String kid, String kemAlg, Map<String, String> metadata) {
    StringBuilder sb = new StringBuilder(128);
    sb.append(format).append('\n').append(kid).append('\n').append(kemAlg).append('\n');
    TreeMap<String, String> sorted = new TreeMap<>(metadata);
    for (Map.Entry<String, String> e : sorted.entrySet()) {
      sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
    }
    return sb.toString().getBytes(StandardCharsets.UTF_8);
  }
}
