package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// An email address with an optional display name.
@ValueBased
public record Address(String email, @Nullable String name) {

  public Address {
    if (email.isBlank() || email.contains("\r") || email.contains("\n")) {
      throw new IllegalArgumentException("invalid email address");
    }
    if (name != null && (name.contains("\r") || name.contains("\n"))) {
      throw new IllegalArgumentException("display name must not contain line breaks");
    }
  }

  public static Address of(String email) {
    return new Address(email.strip(), null);
  }

  public static Address of(String email, @Nullable String name) {
    String cleanName = name == null || name.isBlank() ? null : name.strip();
    return new Address(email.strip(), cleanName);
  }

  /// Formats as `Name <email>` when a display name is present, or `email` alone.
  public String formatted() {
    if (name == null || name.isEmpty()) {
      return email;
    }
    String escaped = name.replace("\\", "\\\\").replace("\"", "\\\"");
    return "\"" + escaped + "\" <" + email + ">";
  }
}
