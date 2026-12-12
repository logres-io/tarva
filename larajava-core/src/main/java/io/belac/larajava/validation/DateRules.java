package io.belac.larajava.validation;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/// `after`, `afterOrEqual`, `before`, `beforeOrEqual` and the `today` shorthands. The other side
/// is a date (`2026-12-11`, an RFC 3339 instant), a word read from the application's clock
/// (`today`, `tomorrow`, `yesterday`, `now`; days start at midnight UTC), or another field.
final class DateRules {

  private static final Duration DAY = Duration.ofDays(1);

  private DateRules() {}

  /// `sign` is 1 for after, -1 for before.
  static Rule compare(String name, String other, int sign, boolean orEqual, String message) {
    Instant fixed = Dates.parse(other);
    boolean word = isWord(other);
    String shown = message.replace(":date",
        fixed != null || word ? other : Messages.label(other));
    return NamedRule.of(name, ctx -> {
      String t = ctx.text();
      Instant value = t == null ? null : Dates.parse(t);
      Instant limit = fixed != null ? fixed : word ? fromClock(other, ctx) : field(other, ctx);
      if (value == null || limit == null) {
        ctx.fail(shown);
        return;
      }
      int c = value.compareTo(limit);
      if (!(c * sign > 0 || (orEqual && c == 0))) {
        ctx.fail(shown);
      }
    });
  }

  private static boolean isWord(String s) {
    return s.equals("today") || s.equals("tomorrow") || s.equals("yesterday") || s.equals("now");
  }

  private static Instant fromClock(String word, RuleContext ctx) {
    Instant now = ctx.now();
    if (word.equals("now")) {
      return now;
    }
    Instant today = now.truncatedTo(ChronoUnit.DAYS);
    return switch (word) {
      case "tomorrow" -> today.plus(DAY);
      case "yesterday" -> today.minus(DAY);
      default -> today;
    };
  }

  private static @Nullable Instant field(String path, RuleContext ctx) {
    InputData other = ctx.lookup(path);
    String t = other == null ? null : other.text();
    return t == null ? null : Dates.parse(t);
  }
}
