package io.belac.larajava.database;

import io.belac.larajava.config.ConfigException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/// Precision to which Larajava truncates timestamps written by models (`DB_TIME_PRECISION`).
public enum TimePrecision {
  SECONDS(ChronoUnit.SECONDS),
  MILLIS(ChronoUnit.MILLIS),
  MICROS(ChronoUnit.MICROS);

  private final ChronoUnit unit;

  TimePrecision(ChronoUnit unit) {
    this.unit = unit;
  }

  public ChronoUnit unit() {
    return unit;
  }

  public Instant truncate(Instant instant) {
    return instant.truncatedTo(unit);
  }

  public static TimePrecision parse(String value) {
    return switch (value.strip().toLowerCase(Locale.ROOT)) {
      case "seconds", "second", "s", "0" -> SECONDS;
      case "millis", "millisecond", "milliseconds", "ms", "3" -> MILLIS;
      case "micros", "microsecond", "microseconds", "us", "6" -> MICROS;
      default -> throw new ConfigException(
          "DB_TIME_PRECISION must be seconds, millis, or micros, not '" + value + "'");
    };
  }
}
