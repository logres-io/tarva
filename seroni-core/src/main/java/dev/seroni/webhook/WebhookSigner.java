package dev.seroni.webhook;

import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.crypto.pq.SigningKeyRing;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/// Signs and verifies webhook payloads with replay protection (`X-Seroni-Timestamp`) using either:
///
/// - **Shared secret `HMAC-SHA256`** (with optional previous-secret grace period for rotation), or
/// - **Asymmetric / Post-Quantum `SigningKeyPair` / `SigningKeyRing`** (`Ed25519`, `ML-DSA-44`/`65`/`87`,
///   or `Ed25519+ML-DSA-65` hybrid).
public final class WebhookSigner {

  public static final String HMAC_SHA256 = "HMAC-SHA256";
  public static final Duration DEFAULT_TOLERANCE = Duration.ofMinutes(5);

  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder B64_URL_DEC = Base64.getUrlDecoder();
  private static final HexFormat HEX = HexFormat.of();

  private WebhookSigner() {}

  /// Signs `payload` with a shared secret using `HMAC-SHA256`.
  public static WebhookSignature signHmac(String secret, byte[] payload, InstantSource clock) {
    long ts = clock.instant().getEpochSecond();
    String hex = hmacHex(secret, signingInput(ts, payload));
    return new WebhookSignature(ts, HMAC_SHA256, null, hex);
  }

  /// Signs `payload` using a classical (`Ed25519`), post-quantum (`ML-DSA-*`), or hybrid keypair.
  public static WebhookSignature signKey(SigningKeyPair key, byte[] payload, InstantSource clock) {
    long ts = clock.instant().getEpochSecond();
    byte[] sig = key.sign(signingInput(ts, payload));
    return new WebhookSignature(ts, key.algorithm().id(), key.kid(), B64_URL.encodeToString(sig));
  }

  /// Verifies an `HMAC-SHA256` webhook signature in constant time, optionally accepting a
  /// grace-period `previousSecret` during rotation.
  public static boolean verifyHmac(
      String secret,
      @Nullable String previousSecret,
      byte[] payload,
      WebhookSignature sig,
      Duration tolerance,
      InstantSource clock) {
    if (!HMAC_SHA256.equals(sig.algorithm()) || !withinTolerance(sig.timestamp(), tolerance, clock)) {
      return false;
    }
    byte[] input = signingInput(sig.timestamp(), payload);
    byte[] actual = sig.signature().getBytes(StandardCharsets.US_ASCII);
    boolean okCurrent =
        MessageDigest.isEqual(actual, hmacHex(secret, input).getBytes(StandardCharsets.US_ASCII));
    if (okCurrent) {
      return true;
    }
    if (previousSecret != null && !previousSecret.isEmpty()) {
      return MessageDigest.isEqual(
          actual, hmacHex(previousSecret, input).getBytes(StandardCharsets.US_ASCII));
    }
    return false;
  }

  /// Verifies an asymmetric / post-quantum / hybrid webhook signature against `keys`.
  public static boolean verifyKey(
      SigningKeyRing keys,
      byte[] payload,
      WebhookSignature sig,
      Duration tolerance,
      InstantSource clock) {
    if (sig.keyId() == null || sig.keyId().isEmpty() || !withinTolerance(sig.timestamp(), tolerance, clock)) {
      return false;
    }
    SigningKeyPair kp = keys.find(sig.keyId());
    if (kp == null || !kp.algorithm().id().equals(sig.algorithm())) {
      return false;
    }
    byte[] rawSig;
    try {
      rawSig = B64_URL_DEC.decode(sig.signature());
    } catch (IllegalArgumentException e) {
      return false;
    }
    return kp.verify(signingInput(sig.timestamp(), payload), rawSig);
  }

  static byte[] signingInput(long timestamp, byte[] payload) {
    byte[] prefix = (Long.toString(timestamp) + ".").getBytes(StandardCharsets.US_ASCII);
    byte[] out = new byte[prefix.length + payload.length];
    System.arraycopy(prefix, 0, out, 0, prefix.length);
    System.arraycopy(payload, 0, out, prefix.length, payload.length);
    return out;
  }

  private static boolean withinTolerance(long timestamp, Duration tolerance, InstantSource clock) {
    long now = clock.instant().getEpochSecond();
    long diff = Math.abs(now - timestamp);
    return diff <= tolerance.getSeconds();
  }

  private static String hmacHex(String secret, byte[] data) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HEX.formatHex(mac.doFinal(data));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }
}
