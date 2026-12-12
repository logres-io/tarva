package io.belac.larajava.schedule;

import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/// Zero-dependency 5-field cron expression parser and zero-allocation matcher
/// (`<minute> <hour> <day-of-month> <month> <day-of-week>`).
///
/// Supports `*`, `*/n`, single values, ranges `a-b`, stepped ranges `a-b/n`, open stepped ranges
/// `a/n`, comma-separated lists, month names (`JAN`–`DEC`), weekday names (`SUN`–`SAT`, with both
/// `0` and `7` accepted for Sunday), and standard macros (`@yearly`, `@annually`, `@monthly`,
/// `@weekly`, `@daily`, `@midnight`, `@hourly`).
public final class CronExpression {

  private static final String[] MONTH_NAMES = {
    "", "JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"
  };

  private static final String[] DOW_NAMES = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};

  private final String expression;
  private final long minuteMask;
  private final int hourMask;
  private final int dayOfMonthMask;
  private final int monthMask;
  private final int dayOfWeekMask;
  private final boolean domRestricted;
  private final boolean dowRestricted;

  private CronExpression(
      String expression,
      long minuteMask,
      int hourMask,
      int dayOfMonthMask,
      int monthMask,
      int dayOfWeekMask,
      boolean domRestricted,
      boolean dowRestricted) {
    this.expression = expression;
    this.minuteMask = minuteMask;
    this.hourMask = hourMask;
    this.dayOfMonthMask = dayOfMonthMask;
    this.monthMask = monthMask;
    this.dayOfWeekMask = dayOfWeekMask;
    this.domRestricted = domRestricted;
    this.dowRestricted = dowRestricted;
  }

  /// Parses a 5-field cron expression or macro. Throws [InvalidCronExpressionException] if invalid.
  public static CronExpression parse(String raw) {
    String trimmed = raw.strip();
    if (trimmed.isEmpty()) {
      throw new InvalidCronExpressionException("cron expression must not be blank");
    }
    String normalized = expandMacro(trimmed);
    String[] parts = normalized.split("\\s+");
    if (parts.length != 5) {
      throw new InvalidCronExpressionException(
          "expected 5 cron fields, got " + parts.length + " in '" + raw + "'");
    }
    long minutes = parseField(parts[0], 0, 59, false, false, raw);
    int hours = (int) parseField(parts[1], 0, 23, false, false, raw);
    int dom = (int) parseField(parts[2], 1, 31, false, false, raw);
    int months = (int) parseField(parts[3], 1, 12, true, false, raw);
    int dow = (int) parseField(parts[4], 0, 7, false, true, raw);
    boolean domRestricted = !isWildcard(parts[2]);
    boolean dowRestricted = !isWildcard(parts[4]);
    return new CronExpression(
        normalized, minutes, hours, dom, months, dow, domRestricted, dowRestricted);
  }

  /// Returns the normalized 5-field cron expression string.
  public String expression() {
    return expression;
  }

  /// Returns a new expression with the given field (0=min, 1=hour, 2=dom, 3=month, 4=dow) replaced.
  public CronExpression withField(int fieldIndex, String value) {
    String[] parts = expression.split("\\s+");
    parts[fieldIndex] = value;
    return parse(String.join(" ", parts));
  }

  /// Returns `true` if `dateTime` matches this cron expression (minute precision; zero allocations).
  public boolean isDue(ZonedDateTime dateTime) {
    if (((minuteMask >>> dateTime.getMinute()) & 1L) == 0L) {
      return false;
    }
    if (((hourMask >>> dateTime.getHour()) & 1) == 0) {
      return false;
    }
    if (((monthMask >>> dateTime.getMonthValue()) & 1) == 0) {
      return false;
    }
    return matchesDay(dateTime);
  }

  /// Computes the next matching [ZonedDateTime] strictly after `from`.
  public ZonedDateTime nextRunAfter(ZonedDateTime from) {
    ZonedDateTime dt = from.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
    int maxYear = dt.getYear() + 8;
    while (dt.getYear() <= maxYear) {
      if (((monthMask >>> dt.getMonthValue()) & 1) == 0) {
        dt = dt.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0);
        continue;
      }
      if (!matchesDay(dt)) {
        dt = dt.plusDays(1).withHour(0).withMinute(0);
        continue;
      }
      if (((hourMask >>> dt.getHour()) & 1) == 0) {
        dt = dt.plusHours(1).withMinute(0);
        continue;
      }
      if (((minuteMask >>> dt.getMinute()) & 1L) == 0L) {
        dt = dt.plusMinutes(1);
        continue;
      }
      return dt;
    }
    throw new InvalidCronExpressionException(
        "cron expression '" + expression + "' has no matching date within 8 years");
  }

  private boolean matchesDay(ZonedDateTime dt) {
    boolean domMatch = ((dayOfMonthMask >>> dt.getDayOfMonth()) & 1) != 0;
    int dow = dt.getDayOfWeek().getValue() % 7; // Sunday = 0, Monday = 1, ..., Saturday = 6
    boolean dowMatch = ((dayOfWeekMask >>> dow) & 1) != 0;
    if (domRestricted && dowRestricted) {
      return domMatch || dowMatch;
    }
    return domMatch && dowMatch;
  }

  private static String expandMacro(String trimmed) {
    if (!trimmed.startsWith("@")) {
      return trimmed;
    }
    return switch (trimmed.toLowerCase(Locale.ROOT)) {
      case "@yearly", "@annually" -> "0 0 1 1 *";
      case "@monthly" -> "0 0 1 * *";
      case "@weekly" -> "0 0 * * 0";
      case "@daily", "@midnight" -> "0 0 * * *";
      case "@hourly" -> "0 * * * *";
      default -> throw new InvalidCronExpressionException("unknown cron macro: " + trimmed);
    };
  }

  private static boolean isWildcard(String field) {
    return field.equals("*") || field.equals("*/1");
  }

  private static long parseField(
      String field, int min, int max, boolean monthNames, boolean dowField, String fullExpr) {
    long mask = 0L;
    String[] items = field.split(",", -1);
    for (String item : items) {
      if (item.isEmpty()) {
        throw new InvalidCronExpressionException(
            "empty list element in cron field '" + field + "' of '" + fullExpr + "'");
      }
      mask |= parseSegment(item, min, max, monthNames, dowField, fullExpr);
    }
    if (mask == 0L) {
      throw new InvalidCronExpressionException(
          "cron field '" + field + "' matched no values in '" + fullExpr + "'");
    }
    return mask;
  }

  private static long parseSegment(
      String segment, int min, int max, boolean monthNames, boolean dowField, String fullExpr) {
    int slash = segment.indexOf('/');
    String base = slash >= 0 ? segment.substring(0, slash) : segment;
    int step = 1;
    if (slash >= 0) {
      String stepStr = segment.substring(slash + 1);
      step = parseInt(stepStr, fullExpr);
      if (step <= 0) {
        throw new InvalidCronExpressionException(
            "step must be positive in '" + segment + "' of '" + fullExpr + "'");
      }
    }

    int start;
    int end;
    int effectiveMax = dowField ? 6 : max;
    if (base.equals("*")) {
      start = min;
      end = effectiveMax;
    } else {
      int dash = base.indexOf('-');
      if (dash >= 0) {
        String startStr = base.substring(0, dash);
        String endStr = base.substring(dash + 1);
        start = parseAtom(startStr, min, max, monthNames, dowField, false, fullExpr);
        end = parseAtom(endStr, min, max, monthNames, dowField, start > 0, fullExpr);
        if (end < start) {
          throw new InvalidCronExpressionException(
              "range start exceeds end in '" + segment + "' of '" + fullExpr + "'");
        }
      } else {
        start = parseAtom(base, min, max, monthNames, dowField, false, fullExpr);
        end = slash >= 0 ? effectiveMax : start;
      }
    }

    long mask = 0L;
    for (int v = start; v <= end; v += step) {
      int bit = dowField ? (v % 7) : v;
      mask |= (1L << bit);
    }
    return mask;
  }

  private static int parseAtom(
      String token,
      int min,
      int max,
      boolean monthNames,
      boolean dowField,
      boolean treatSunAsSeven,
      String fullExpr) {
    if (token.isEmpty()) {
      throw new InvalidCronExpressionException("empty cron token in '" + fullExpr + "'");
    }
    String upper = token.toUpperCase(Locale.ROOT);
    if (monthNames) {
      for (int i = 1; i < MONTH_NAMES.length; i++) {
        if (MONTH_NAMES[i].equals(upper)) {
          return i;
        }
      }
    }
    if (dowField) {
      for (int i = 0; i < DOW_NAMES.length; i++) {
        if (DOW_NAMES[i].equals(upper)) {
          return (i == 0 && treatSunAsSeven) ? 7 : i;
        }
      }
    }
    int value = parseInt(token, fullExpr);
    if (value < min || value > max) {
      throw new InvalidCronExpressionException(
          "value " + value + " out of range [" + min + "," + max + "] in '" + fullExpr + "'");
    }
    if (dowField && value == 0 && treatSunAsSeven) {
      return 7;
    }
    return value;
  }

  private static int parseInt(String token, String fullExpr) {
    try {
      return Integer.parseInt(token);
    } catch (NumberFormatException e) {
      throw new InvalidCronExpressionException(
          "invalid number '" + token + "' in cron expression '" + fullExpr + "'");
    }
  }

  @Override
  public String toString() {
    return expression;
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof CronExpression other && expression.equals(other.expression);
  }

  @Override
  public int hashCode() {
    return expression.hashCode();
  }
}
