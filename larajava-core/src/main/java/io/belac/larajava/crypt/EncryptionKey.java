package io.belac.larajava.crypt;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.ConfigException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.spec.SecretKeySpec;

/// A symmetric encryption key of the length required by its [Cipher], redacted in `toString()`.
@ValueBased
public final class EncryptionKey {

  private static final String BASE64_PREFIX = "base64:";

  private final byte[] raw;

  private EncryptionKey(byte[] raw) {
    this.raw = raw;
  }

  /// Parses an `APP_KEY` or `APP_PREVIOUS_KEYS` entry (`base64:...` or raw UTF-8 bytes) and
  /// checks that its length matches `cipher`.
  public static EncryptionKey parse(String value, Cipher cipher, String envName) {
    String trimmed = value.strip();
    byte[] decoded;
    if (trimmed.startsWith(BASE64_PREFIX)) {
      try {
        decoded = Base64.getDecoder().decode(trimmed.substring(BASE64_PREFIX.length()));
      } catch (IllegalArgumentException e) {
        throw new ConfigException(envName + " is not valid base64");
      }
    } else {
      decoded = trimmed.getBytes(StandardCharsets.UTF_8);
    }
    if (decoded.length != cipher.keyBytes()) {
      throw new ConfigException(
          envName + " must be " + cipher.keyBytes() + " bytes for " + cipher.label()
              + ", not " + decoded.length);
    }
    return new EncryptionKey(decoded);
  }

  /// Wraps raw key bytes (copied defensively).
  public static EncryptionKey of(byte[] bytes, Cipher cipher) {
    if (bytes.length != cipher.keyBytes()) {
      throw new IllegalArgumentException(
          "key must be " + cipher.keyBytes() + " bytes for " + cipher.label()
              + ", not " + bytes.length);
    }
    return new EncryptionKey(bytes.clone());
  }

  SecretKeySpec aesKey() {
    return new SecretKeySpec(raw, "AES");
  }

  SecretKeySpec hmacKey() {
    return new SecretKeySpec(raw, "HmacSHA256");
  }

  public int length() {
    return raw.length;
  }

  @Override
  public boolean equals(Object obj) {
    return obj instanceof EncryptionKey other && Arrays.equals(raw, other.raw);
  }

  @Override
  public int hashCode() {
    return Arrays.hashCode(raw);
  }

  @Override
  public String toString() {
    return "EncryptionKey([redacted])";
  }
}
