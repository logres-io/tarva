package io.belac.larajava.crypt;

import io.belac.larajava.config.ConfigException;
import java.util.Locale;

/// Supported authenticated encryption ciphers, matching Laravel's `APP_CIPHER` choices.
public enum Cipher {
  AES_256_CBC("AES-256-CBC", 32, 16, false),
  AES_128_CBC("AES-128-CBC", 16, 16, false),
  AES_256_GCM("AES-256-GCM", 32, 12, true),
  AES_128_GCM("AES-128-GCM", 16, 12, true);

  private final String label;
  private final int keyBytes;
  private final int ivBytes;
  private final boolean gcm;

  Cipher(String label, int keyBytes, int ivBytes, boolean gcm) {
    this.label = label;
    this.keyBytes = keyBytes;
    this.ivBytes = ivBytes;
    this.gcm = gcm;
  }

  public String label() {
    return label;
  }

  public int keyBytes() {
    return keyBytes;
  }

  public int ivBytes() {
    return ivBytes;
  }

  public boolean isGcm() {
    return gcm;
  }

  /// Parses an `APP_CIPHER` value (`AES-256-CBC`, `AES-128-CBC`, `AES-256-GCM`, `AES-128-GCM`).
  public static Cipher parse(String value) {
    String normalized = value.strip().toUpperCase(Locale.ROOT);
    for (Cipher c : values()) {
      if (c.label.equals(normalized) || c.name().equals(normalized)) {
        return c;
      }
    }
    throw new ConfigException(
        "APP_CIPHER must be AES-256-CBC, AES-128-CBC, AES-256-GCM or AES-128-GCM, not '"
            + value + "'");
  }
}
