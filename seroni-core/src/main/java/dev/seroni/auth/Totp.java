package dev.seroni.auth;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/// Pure-Java RFC 6238 TOTP (Two-Factor Authentication) generator and verifier (HMAC-SHA1,
/// 6 digits, 30-second window, ±1-step drift tolerance) plus recovery code generation.
public final class Totp {

  private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
  private static final long STEP_SECONDS = 30L;
  private static final int DIGITS = 6;
  private static final int MODULUS = 1_000_000;
  private static final SecureRandom RANDOM = new SecureRandom();

  private Totp() {}

  /// Generates a 160-bit Base32-encoded TOTP shared secret.
  public static String generateSecret() {
    byte[] raw = new byte[20];
    RANDOM.nextBytes(raw);
    return base32Encode(raw);
  }

  /// Generates `count` single-use recovery codes (e.g. `ABCD-EFGH-IJKL`).
  public static List<String> generateRecoveryCodes(int count) {
    String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    List<String> codes = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      StringBuilder sb = new StringBuilder(14);
      for (int j = 0; j < 12; j++) {
        if (j > 0 && j % 4 == 0) {
          sb.append('-');
        }
        sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
      }
      codes.add(sb.toString());
    }
    return List.copyOf(codes);
  }

  /// Builds a standard `otpauth://totp/...` URI for authenticator apps (1Password, Google Auth,
  /// Authy, Microsoft Authenticator).
  public static String provisioningUri(String issuer, String accountName, String base32Secret) {
    String label = encode(issuer) + ":" + encode(accountName);
    return "otpauth://totp/" + label
        + "?secret=" + encode(base32Secret)
        + "&issuer=" + encode(issuer)
        + "&algorithm=SHA1&digits=" + DIGITS
        + "&period=" + STEP_SECONDS;
  }

  /// Computes the 6-digit TOTP code for `base32Secret` at `instant`.
  public static String codeAt(String base32Secret, Instant instant) {
    return hotp(base32Decode(base32Secret), instant.getEpochSecond() / STEP_SECONDS);
  }

  /// Verifies a user-supplied 6-digit TOTP code against `clock` with ±1 time-step drift window.
  public static boolean verify(String base32Secret, String code, InstantSource clock) {
    return verify(base32Secret, code, clock, 1);
  }

  public static boolean verify(
      String base32Secret, String code, InstantSource clock, int windowSteps) {
    if (code.length() != DIGITS) {
      return false;
    }
    byte[] key;
    try {
      key = base32Decode(base32Secret);
    } catch (IllegalArgumentException e) {
      return false;
    }
    long step = clock.instant().getEpochSecond() / STEP_SECONDS;
    byte[] actual = code.getBytes(StandardCharsets.US_ASCII);
    boolean matched = false;
    for (long delta = -windowSteps; delta <= windowSteps; delta++) {
      String expected = hotp(key, step + delta);
      if (java.security.MessageDigest.isEqual(actual, expected.getBytes(StandardCharsets.US_ASCII))) {
        matched = true;
      }
    }
    return matched;
  }

  private static String hotp(byte[] key, long counter) {
    try {
      Mac mac = Mac.getInstance("HmacSHA1");
      mac.init(new SecretKeySpec(key, "HmacSHA1"));
      byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
      int offset = hash[hash.length - 1] & 0x0f;
      int binary = ((hash[offset] & 0x7f) << 24)
          | ((hash[offset + 1] & 0xff) << 16)
          | ((hash[offset + 2] & 0xff) << 8)
          | (hash[offset + 3] & 0xff);
      int otp = binary % MODULUS;
      String s = Integer.toString(otp);
      return "0".repeat(DIGITS - s.length()) + s;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA1 unavailable", e);
    }
  }

  static String base32Encode(byte[] data) {
    StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
    int buffer = 0;
    int bitsLeft = 0;
    for (byte b : data) {
      buffer = (buffer << 8) | (b & 0xff);
      bitsLeft += 8;
      while (bitsLeft >= 5) {
        out.append(BASE32.charAt((buffer >> (bitsLeft - 5)) & 0x1f));
        bitsLeft -= 5;
      }
    }
    if (bitsLeft > 0) {
      out.append(BASE32.charAt((buffer << (5 - bitsLeft)) & 0x1f));
    }
    return out.toString();
  }

  static byte[] base32Decode(String encoded) {
    String clean = encoded.replace("=", "").replace(" ", "").toUpperCase(java.util.Locale.ROOT);
    byte[] out = new byte[(clean.length() * 5) / 8];
    int buffer = 0;
    int bitsLeft = 0;
    int count = 0;
    for (int i = 0; i < clean.length(); i++) {
      int val = BASE32.indexOf(clean.charAt(i));
      if (val < 0) {
        throw new IllegalArgumentException("invalid Base32 character: " + clean.charAt(i));
      }
      buffer = (buffer << 5) | val;
      bitsLeft += 5;
      if (bitsLeft >= 8) {
        out[count++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xff);
        bitsLeft -= 8;
      }
    }
    return out;
  }

  private static String encode(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }
}
