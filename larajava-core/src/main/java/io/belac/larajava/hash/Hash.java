package io.belac.larajava.hash;

import io.belac.larajava.validation.Rule;
import java.nio.charset.StandardCharsets;

/// Static facade over [Hasher], matching Laravel's `Hash::` and Go's `hash.`.
public final class Hash {

  private static final Rule PASSWORD_BYTES = ctx -> {
    if (ctx.value() == null || !ctx.value().isScalar()) {
      return;
    }
    String text = ctx.value().text();
    if (text != null && text.getBytes(StandardCharsets.UTF_8).length > Bcrypt.MAX_PASSWORD_BYTES) {
      ctx.fail("The :attribute field must not be greater than 72 bytes.");
    }
  };

  private Hash() {}

  public static Hasher hasher() {
    return Hasher.KEY.get();
  }

  public static PasswordHash make(String password) {
    return hasher().make(password);
  }

  public static PasswordHash make(Password password) {
    return hasher().make(password);
  }

  public static boolean check(String password, String storedHash) {
    return hasher().check(password, storedHash);
  }

  public static boolean check(String password, PasswordHash storedHash) {
    return hasher().check(password, storedHash);
  }

  public static boolean needsRehash(String storedHash) {
    return hasher().needsRehash(storedHash);
  }

  public static boolean needsRehash(PasswordHash storedHash) {
    return hasher().needsRehash(storedHash);
  }

  /// Validation rule checking bcrypt's 72-byte UTF-8 password limit (matching Go's `hash.Password`).
  public static Rule passwordRule() {
    return PASSWORD_BYTES;
  }
}
