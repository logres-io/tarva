package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.util.NoSuchElementException;
import org.jspecify.annotations.Nullable;

/// A field that may be left out. When it is absent every rule of the field is skipped, and the
/// handler can tell "not sent" from "sent as null" (a `PATCH` that clears a column).
///
/// @param present whether the request carried the field (possibly as null)
/// @param value the value, or null when absent or sent as null
@ValueBased
public record Sometimes<T>(boolean present, @Nullable T value) {

  private static final Sometimes<?> ABSENT = new Sometimes<>(false, null);

  /// Refuses a value when not present.
  public Sometimes {
    if (!present && value != null) {
      throw new IllegalArgumentException("an absent value has no value");
    }
  }

  /// Not sent.
  @SuppressWarnings("unchecked")
  public static <T> Sometimes<T> absent() {
    return (Sometimes<T>) ABSENT;
  }

  /// Sent, possibly as null.
  public static <T> Sometimes<T> of(@Nullable T value) {
    return new Sometimes<>(true, value);
  }

  /// The value; throws [NoSuchElementException] when absent or null.
  public T get() {
    T v = value;
    if (v == null) {
      throw new NoSuchElementException(present ? "the value was sent as null" : "no value sent");
    }
    return v;
  }

  /// The value, or `fallback` when absent or null.
  public T orElse(T fallback) {
    T v = value;
    return v == null ? fallback : v;
  }

  /// Whether it is present, never the value, so it is safe to log.
  @Override
  public String toString() {
    return present ? "Sometimes[present]" : "Sometimes[absent]";
  }
}
