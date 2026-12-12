package io.belac.larajava.crypt;

/// Static entry point to the application's [Encrypter], like Laravel's `Crypt::` and Go's `crypt.`.
public final class Crypt {

  private Crypt() {}

  public static Encrypter encrypter() {
    return Encrypter.KEY.get();
  }

  public static String encryptString(String plaintext) {
    return encrypter().encryptString(plaintext);
  }

  public static String decryptString(String payload) {
    return encrypter().decryptString(payload);
  }

  public static Decrypted decryptStringResult(String payload) {
    return encrypter().decryptStringResult(payload);
  }

  public static String encrypt(Object value) {
    return encrypter().encrypt(value);
  }

  public static <T> T decrypt(String payload, Class<T> type) {
    return encrypter().decrypt(payload, type);
  }

  public static String generateKey() {
    return Encrypter.generateKey();
  }

  public static String generateKey(Cipher cipher) {
    return Encrypter.generateKey(cipher);
  }
}
