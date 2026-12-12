package io.belac.larajava.validation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import org.jspecify.annotations.Nullable;

/// Reads dates from input: RFC 3339 instants (`2026-12-11T09:30:00Z`, with any offset), ISO
/// dates (`2026-12-11`, read as midnight UTC) and ISO date-times without an offset (read as
/// UTC).
final class Dates {

  private Dates() {}

  /// The instant `text` names, or null when it is not a date.
  static @Nullable Instant parse(String text) {
    if (text.length() < 10 || !Character.isDigit(text.charAt(0))) {
      return null;
    }
    try {
      if (text.length() == 10) {
        return LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant();
      }
      char last = text.charAt(text.length() - 1);
      boolean hasOffset = last == 'Z' || last == 'z' || text.lastIndexOf('+') > 10
          || text.lastIndexOf('-') > 10;
      if (hasOffset) {
        return OffsetDateTime.parse(text.replace('z', 'Z').replace('t', 'T')).toInstant();
      }
      return LocalDateTime.parse(text.replace('t', 'T')).toInstant(ZoneOffset.UTC);
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /// An RFC 3339 instant only (an offset is required).
  static @Nullable Instant parseInstant(String text) {
    try {
      return OffsetDateTime.parse(text.replace('z', 'Z').replace('t', 'T')).toInstant();
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /// An ISO date (`2026-12-11`) only.
  static @Nullable LocalDate parseLocalDate(String text) {
    if (text.length() != 10) {
      return null;
    }
    try {
      return LocalDate.parse(text);
    } catch (DateTimeParseException e) {
      return null;
    }
  }
}
