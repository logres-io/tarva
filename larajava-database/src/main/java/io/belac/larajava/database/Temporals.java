package io.belac.larajava.database;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/// Dates and times as SQLite stores them: ISO-8601 text with microseconds, in UTC for instants.
/// Text with the same precision sorts in time order.
final class Temporals {

  private static final DateTimeFormatter INSTANT =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'", Locale.ROOT)
          .withZone(ZoneOffset.UTC);
  private static final DateTimeFormatter LOCAL_DATE_TIME =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS", Locale.ROOT);
  private static final DateTimeFormatter LOCAL_TIME =
      DateTimeFormatter.ofPattern("HH:mm:ss.SSSSSS", Locale.ROOT);

  private Temporals() {}

  /// `2026-12-11T09:30:00.000000Z`
  static String format(Instant instant) {
    return INSTANT.format(instant);
  }

  /// `2026-12-11T09:30:00.000000`
  static String format(LocalDateTime dateTime) {
    return LOCAL_DATE_TIME.format(dateTime);
  }

  /// `09:30:00.000000`
  static String format(LocalTime time) {
    return LOCAL_TIME.format(time);
  }

  /// Reads ISO-8601 text, with `T` or a space between date and time (SQLite's
  /// `CURRENT_TIMESTAMP` uses a space). Text without an offset is taken as UTC.
  static Instant parseInstant(String text) {
    String t = normalize(text);
    if (t.length() == 10) {
      return LocalDate.parse(t).atStartOfDay(ZoneOffset.UTC).toInstant();
    }
    return hasOffset(t)
        ? OffsetDateTime.parse(t).toInstant()
        : LocalDateTime.parse(t).toInstant(ZoneOffset.UTC);
  }

  static LocalDateTime parseLocalDateTime(String text) {
    String t = normalize(text);
    if (t.length() == 10) {
      return LocalDate.parse(t).atStartOfDay();
    }
    return hasOffset(t)
        ? OffsetDateTime.parse(t).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()
        : LocalDateTime.parse(t);
  }

  static LocalDate parseLocalDate(String text) {
    String t = text.strip();
    return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
  }

  private static String normalize(String text) {
    String t = text.strip();
    if (t.length() > 10 && t.charAt(10) == ' ') {
      return t.substring(0, 10) + 'T' + t.substring(11);
    }
    return t;
  }

  private static boolean hasOffset(String t) {
    char last = t.charAt(t.length() - 1);
    if (last == 'Z' || last == 'z') {
      return true;
    }
    for (int i = 11; i < t.length(); i++) {
      char c = t.charAt(i);
      if (c == '+' || c == '-') {
        return true;
      }
    }
    return false;
  }
}
