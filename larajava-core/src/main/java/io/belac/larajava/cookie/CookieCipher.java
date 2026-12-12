package io.belac.larajava.cookie;

import io.belac.larajava.crypt.DecryptException;
import io.belac.larajava.crypt.Encrypter;
import org.jspecify.annotations.Nullable;

/// Encrypts and decrypts cookie values with a name-bound HMAC prefix (`hmac(name)|value`) so a
/// valid ciphertext for one cookie cannot be replayed under another cookie's name.
public final class CookieCipher {

  private CookieCipher() {}

  public static String encrypt(Encrypter encrypter, String cookieName, String plaintext) {
    String prefix = encrypter.hmacHex(cookieName);
    return encrypter.encryptString(prefix + "|" + plaintext);
  }

  /// Decrypts a cookie value and verifies its name binding; returns null when tampered, wrong
  /// cookie name, or undecryptable.
  public static @Nullable String decrypt(
      Encrypter encrypter, String cookieName, String encrypted) {
    String decrypted;
    try {
      decrypted = encrypter.decryptString(encrypted);
    } catch (DecryptException e) {
      return null;
    }
    int sep = decrypted.indexOf('|');
    if (sep <= 0) {
      return null;
    }
    String prefix = decrypted.substring(0, sep);
    if (!encrypter.verifyHmacHex(cookieName, prefix)) {
      return null;
    }
    return decrypted.substring(sep + 1);
  }
}
