package io.belac.larajava.crypt;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import java.util.ArrayList;
import java.util.List;

/// Encryption settings from `APP_KEY`, `APP_PREVIOUS_KEYS` and `APP_CIPHER`.
@ValueBased
public record EncryptionConfig(
    Cipher cipher, EncryptionKey key, List<EncryptionKey> previousKeys) {

  public EncryptionConfig {
    previousKeys = List.copyOf(previousKeys);
  }

  public static EncryptionConfig from(Config config) {
    Cipher cipher = Cipher.parse(config.string("app.cipher", Cipher.AES_256_CBC.label()));
    EncryptionKey current = EncryptionKey.parse(config.require("app.key"), cipher, "APP_KEY");
    String prevRaw = config.raw("app.previous-keys");
    List<EncryptionKey> previous = new ArrayList<>();
    if (prevRaw != null) {
      for (String part : prevRaw.split(",")) {
        if (!part.isBlank()) {
          previous.add(EncryptionKey.parse(part, cipher, "APP_PREVIOUS_KEYS"));
        }
      }
    }
    return new EncryptionConfig(cipher, current, previous);
  }

  public static EncryptionConfig of(String key) {
    return of(key, Cipher.AES_256_CBC);
  }

  public static EncryptionConfig of(String key, Cipher cipher) {
    return new EncryptionConfig(cipher, EncryptionKey.parse(key, cipher, "APP_KEY"), List.of());
  }
}
