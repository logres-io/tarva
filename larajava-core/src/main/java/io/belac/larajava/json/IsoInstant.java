package io.belac.larajava.json;

import java.time.Instant;

/// Writes an [Instant] as ISO-8601 text, the same characters as [Instant#toString()]:
/// `2026-12-13T09:30:00Z`, with 3, 6 or 9 fraction digits when there is a fraction.
///
/// `Instant.toString()` goes through `DateTimeFormatter`, which builds a `LocalDateTime`, a
/// `StringBuilder` and a `String` for each value. A page of models has dozens of timestamps,
/// and formatting them that way was 5-8% of the CPU and a tenth of the allocation of a
/// paginated JSON response. This is plain arithmetic into a caller's array.
final class IsoInstant {

  /// The longest text: `yyyy-MM-ddTHH:mm:ss.nnnnnnnnnZ`.
  static final int MAX_LENGTH = 30;

  private static final long YEAR_0 = -62_167_219_200L; // 0000-01-01T00:00:00Z
  private static final long YEAR_10000 = 253_402_300_800L; // 10000-01-01T00:00:00Z

  private IsoInstant() {}

  /// Writes `instant` at the start of `out`, which holds at least [#MAX_LENGTH] characters,
  /// and returns how many were written; or -1 for a year outside 0000-9999, which has a sign
  /// and more digits and is left to `Instant.toString()`.
  static int write(Instant instant, char[] out) {
    long seconds = instant.getEpochSecond();
    if (seconds < YEAR_0 || seconds >= YEAR_10000) {
      return -1;
    }
    long days = Math.floorDiv(seconds, 86_400L);
    int secondOfDay = (int) (seconds - days * 86_400L);

    // Days since 1970-01-01 to a civil date (Howard Hinnant's algorithm), with the year
    // starting in March so that the leap day comes last.
    long z = days + 719_468L;
    long era = Math.floorDiv(z, 146_097L);
    int dayOfEra = (int) (z - era * 146_097L);
    int yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365;
    int dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100);
    int marchMonth = (5 * dayOfYear + 2) / 153;
    int day = dayOfYear - (153 * marchMonth + 2) / 5 + 1;
    int month = marchMonth < 10 ? marchMonth + 3 : marchMonth - 9;
    int year = (int) (yearOfEra + era * 400) + (month <= 2 ? 1 : 0);

    two(out, 0, year / 100);
    two(out, 2, year % 100);
    out[4] = '-';
    two(out, 5, month);
    out[7] = '-';
    two(out, 8, day);
    out[10] = 'T';
    two(out, 11, secondOfDay / 3600);
    out[13] = ':';
    two(out, 14, secondOfDay / 60 % 60);
    out[16] = ':';
    two(out, 17, secondOfDay % 60);
    int at = 19;
    int nanos = instant.getNano();
    if (nanos != 0) {
      out[at++] = '.';
      int digits = nanos % 1_000_000 == 0 ? 3 : nanos % 1000 == 0 ? 6 : 9;
      int value = digits == 3 ? nanos / 1_000_000 : digits == 6 ? nanos / 1000 : nanos;
      for (int i = at + digits - 1; i >= at; i--) {
        out[i] = (char) ('0' + value % 10);
        value /= 10;
      }
      at += digits;
    }
    out[at++] = 'Z';
    return at;
  }

  private static void two(char[] out, int at, int value) {
    out[at] = (char) ('0' + value / 10);
    out[at + 1] = (char) ('0' + value % 10);
  }
}
