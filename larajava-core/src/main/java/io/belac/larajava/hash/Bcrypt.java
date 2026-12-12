package io.belac.larajava.hash;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/// Pure-Java OpenBSD bcrypt (`$2b$`, `$2a$`, `$2y$`) implementation using EksBlowfish.
///
/// Enforces bcrypt's 72-byte UTF-8 password limit and uses constant-time comparison on verify.
final class Bcrypt {

  static final int MAX_PASSWORD_BYTES = 72;
  static final int MIN_ROUNDS = 4;
  static final int MAX_ROUNDS = 31;

  private static final int[] CRYPT_TEXT = {
      0x4f727068, 0x65616e42, 0x65686f6c, 0x64657253, 0x63727944, 0x6f756274
  };
  private static final char[] BASE64 =
      "./ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
  private static final byte[] INDEX = buildIndex();
  private static final SecureRandom RANDOM = new SecureRandom();

  private Bcrypt() {}

  private static byte[] buildIndex() {
    byte[] table = new byte[128];
    Arrays.fill(table, (byte) -1);
    for (int i = 0; i < BASE64.length; i++) {
      table[BASE64[i]] = (byte) i;
    }
    return table;
  }

  static String hash(String password, int rounds) {
    if (rounds < MIN_ROUNDS || rounds > MAX_ROUNDS) {
      throw new IllegalArgumentException(
          "BCRYPT_ROUNDS must be between " + MIN_ROUNDS + " and " + MAX_ROUNDS + ", not " + rounds);
    }
    byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
    if (passwordBytes.length > MAX_PASSWORD_BYTES) {
      throw new PasswordTooLongException();
    }
    byte[] salt = new byte[16];
    RANDOM.nextBytes(salt);
    return format("$2b$", rounds, salt, cryptRaw(passwordBytes, salt, rounds));
  }

  static boolean check(String password, String storedHash) {
    if (storedHash.length() != 60) {
      return false;
    }
    String prefix = storedHash.substring(0, 4);
    if (!("$2b$".equals(prefix) || "$2a$".equals(prefix) || "$2y$".equals(prefix))) {
      return false;
    }
    int rounds = cost(storedHash);
    if (rounds < MIN_ROUNDS || rounds > MAX_ROUNDS) {
      return false;
    }
    byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
    if (passwordBytes.length > MAX_PASSWORD_BYTES) {
      return false;
    }
    byte[] salt = decodeBase64(storedHash.substring(7, 29), 16);
    if (salt == null) {
      return false;
    }
    String computed = format(prefix, rounds, salt, cryptRaw(passwordBytes, salt, rounds));
    return MessageDigest.isEqual(
        computed.getBytes(StandardCharsets.US_ASCII),
        storedHash.getBytes(StandardCharsets.US_ASCII));
  }

  /// Extracts the cost rounds from a bcrypt hash, or returns -1 if malformed.
  static int cost(String storedHash) {
    if (storedHash.length() != 60 || storedHash.charAt(0) != '$' || storedHash.charAt(3) != '$'
        || storedHash.charAt(6) != '$') {
      return -1;
    }
    char tens = storedHash.charAt(4);
    char ones = storedHash.charAt(5);
    if (tens < '0' || tens > '9' || ones < '0' || ones > '9') {
      return -1;
    }
    return (tens - '0') * 10 + (ones - '0');
  }

  private static byte[] cryptRaw(byte[] rawPassword, byte[] salt, int rounds) {
    // OpenBSD 2b/2a/2y appends a NUL terminator unless the password is already 72 bytes.
    byte[] key = rawPassword.length < MAX_PASSWORD_BYTES
        ? Arrays.copyOf(rawPassword, rawPassword.length + 1)
        : rawPassword;
    int[] p = BcryptTables.P.clone();
    int[] s = BcryptTables.S.clone();

    eksKey(p, s, salt, key);
    long iterations = 1L << rounds;
    for (long i = 0; i < iterations; i++) {
      keySchedule(p, s, key);
      keySchedule(p, s, salt);
    }

    int[] cdata = CRYPT_TEXT.clone();
    for (int i = 0; i < 64; i++) {
      for (int j = 0; j < 6; j += 2) {
        encipher(p, s, cdata, j);
      }
    }

    byte[] out = new byte[24];
    for (int i = 0; i < 6; i++) {
      out[i * 4] = (byte) (cdata[i] >>> 24);
      out[i * 4 + 1] = (byte) (cdata[i] >>> 16);
      out[i * 4 + 2] = (byte) (cdata[i] >>> 8);
      out[i * 4 + 3] = (byte) cdata[i];
    }
    return out;
  }

  private static void eksKey(int[] p, int[] s, byte[] salt, byte[] key) {
    int[] keyOff = {0};
    for (int i = 0; i < p.length; i++) {
      p[i] ^= nextWord(key, keyOff);
    }
    int[] saltOff = {0};
    int[] lr = {0, 0};
    for (int i = 0; i < p.length; i += 2) {
      lr[0] ^= nextWord(salt, saltOff);
      lr[1] ^= nextWord(salt, saltOff);
      encipher(p, s, lr, 0);
      p[i] = lr[0];
      p[i + 1] = lr[1];
    }
    for (int i = 0; i < s.length; i += 2) {
      lr[0] ^= nextWord(salt, saltOff);
      lr[1] ^= nextWord(salt, saltOff);
      encipher(p, s, lr, 0);
      s[i] = lr[0];
      s[i + 1] = lr[1];
    }
  }

  private static void keySchedule(int[] p, int[] s, byte[] data) {
    int[] off = {0};
    for (int i = 0; i < p.length; i++) {
      p[i] ^= nextWord(data, off);
    }
    int[] lr = {0, 0};
    for (int i = 0; i < p.length; i += 2) {
      encipher(p, s, lr, 0);
      p[i] = lr[0];
      p[i + 1] = lr[1];
    }
    for (int i = 0; i < s.length; i += 2) {
      encipher(p, s, lr, 0);
      s[i] = lr[0];
      s[i + 1] = lr[1];
    }
  }

  private static int nextWord(byte[] data, int[] off) {
    int word = 0;
    int pos = off[0];
    int len = data.length;
    for (int i = 0; i < 4; i++) {
      word = (word << 8) | (data[pos] & 0xff);
      pos++;
      if (pos >= len) {
        pos = 0;
      }
    }
    off[0] = pos;
    return word;
  }

  private static void encipher(int[] p, int[] s, int[] lr, int offset) {
    int l = lr[offset] ^ p[0];
    int r = lr[offset + 1];
    for (int i = 0; i < 16; i += 2) {
      r ^= f(s, l) ^ p[i + 1];
      l ^= f(s, r) ^ p[i + 2];
    }
    lr[offset] = r ^ p[17];
    lr[offset + 1] = l;
  }

  private static int f(int[] s, int x) {
    int a = s[(x >>> 24) & 0xff];
    int b = s[256 + ((x >>> 16) & 0xff)];
    int c = s[512 + ((x >>> 8) & 0xff)];
    int d = s[768 + (x & 0xff)];
    return ((a + b) ^ c) + d;
  }

  private static String format(String prefix, int rounds, byte[] salt, byte[] digest) {
    StringBuilder sb = new StringBuilder(60);
    sb.append(prefix);
    if (rounds < 10) {
      sb.append('0');
    }
    sb.append(rounds).append('$');
    encodeBase64(salt, 16, sb);
    encodeBase64(digest, 23, sb);
    return sb.toString();
  }

  private static void encodeBase64(byte[] data, int len, StringBuilder out) {
    int off = 0;
    while (off < len) {
      int c1 = data[off++] & 0xff;
      out.append(BASE64[(c1 >>> 2) & 0x3f]);
      c1 = (c1 & 0x03) << 4;
      if (off >= len) {
        out.append(BASE64[c1 & 0x3f]);
        break;
      }
      int c2 = data[off++] & 0xff;
      c1 |= (c2 >>> 4) & 0x0f;
      out.append(BASE64[c1 & 0x3f]);
      c1 = (c2 & 0x0f) << 2;
      if (off >= len) {
        out.append(BASE64[c1 & 0x3f]);
        break;
      }
      int c3 = data[off++] & 0xff;
      c1 |= (c3 >>> 6) & 0x03;
      out.append(BASE64[c1 & 0x3f]);
      out.append(BASE64[c3 & 0x3f]);
    }
  }

  private static @Nullable byte[] decodeBase64(String s, int maxLen) {
    byte[] out = new byte[maxLen];
    int off = 0;
    int olen = 0;
    int slen = s.length();
    while (off < slen - 1 && olen < maxLen) {
      int c1 = charIndex(s.charAt(off++));
      int c2 = charIndex(s.charAt(off++));
      if (c1 < 0 || c2 < 0) {
        return null;
      }
      out[olen++] = (byte) ((c1 << 2) | ((c2 & 0x30) >>> 4));
      if (olen >= maxLen || off >= slen) {
        break;
      }
      int c3 = charIndex(s.charAt(off++));
      if (c3 < 0) {
        return null;
      }
      out[olen++] = (byte) (((c2 & 0x0f) << 4) | ((c3 & 0x3c) >>> 2));
      if (olen >= maxLen || off >= slen) {
        break;
      }
      int c4 = charIndex(s.charAt(off++));
      if (c4 < 0) {
        return null;
      }
      out[olen++] = (byte) (((c3 & 0x03) << 6) | c4);
    }
    return olen == maxLen ? out : null;
  }

  private static int charIndex(char c) {
    return c < INDEX.length ? INDEX[c] : -1;
  }
}
