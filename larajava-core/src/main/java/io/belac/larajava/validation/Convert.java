package io.belac.larajava.validation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// The converters the generated binders use, one per supported type. Each reads a present,
/// non-null value and reports a wrong type in Laravel's words.
public final class Convert {

  /// Text as sent (already trimmed). A number, boolean, list or object is a type error.
  public static final Converter<String> STRING = Convert::string;
  /// A whole number (JSON or text), within `long`.
  public static final Converter<Long> LONG = Convert::longValue;
  /// A whole number (JSON or text), within `int`.
  public static final Converter<Integer> INTEGER = Convert::intValue;
  /// A number as PHP's `is_numeric` reads one: `1.5`, `-2`, `1e3`.
  public static final Converter<Double> DOUBLE = Convert::doubleValue;
  /// A number, kept exact.
  public static final Converter<BigDecimal> DECIMAL = Convert::decimal;
  /// `true`, `1`, `"1"`, `"true"`, `"on"`, `"yes"`; `false`, `0`, `"0"`, `"false"`, `"off"`,
  /// `"no"`.
  public static final Converter<Boolean> BOOLEAN = Convert::bool;
  /// An RFC 3339 instant: `2026-12-11T09:30:00Z` or with an offset.
  public static final Converter<Instant> INSTANT = Convert::instant;
  /// An ISO date: `2026-12-11`.
  public static final Converter<LocalDate> LOCAL_DATE = Convert::localDate;
  /// A UUID in `8-4-4-4-12` form.
  public static final Converter<UUID> UUID = Convert::uuid;

  private Convert() {}

  /// An enum constant by name (exact, else ignoring case). `constants` is the enum's
  /// `values()`, read once by the generated class.
  public static <E extends Enum<E>> Converter<E> enumOf(E[] constants) {
    return (value, key, index, errors) -> {
      String text = value.text();
      if (text != null) {
        for (E e : constants) {
          if (e.name().equals(text)) {
            return e;
          }
        }
        for (E e : constants) {
          if (e.name().equalsIgnoreCase(text)) {
            return e;
          }
        }
      }
      return fail(Messages.INVALID, key, index, errors);
    };
  }

  /// A list whose items `element` converts, for `Sometimes<List<T>>`.
  public static <T> Converter<List<T>> listOf(Converter<T> element) {
    return (value, key, index, errors) -> Bind.items(value, Bind.key(key, index), element, errors);
  }

  private static @Nullable String string(
      InputData value, String key, int index, ValidationErrors errors) {
    return value.isString() ? value.text() : fail(Messages.STRING, key, index, errors);
  }

  private static @Nullable Long longValue(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isInteger(text)) {
      try {
        return Long.parseLong(text);
      } catch (NumberFormatException e) {
        // too large: a type error below
      }
    }
    return fail(Messages.INTEGER, key, index, errors);
  }

  private static @Nullable Integer intValue(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isInteger(text)) {
      try {
        return Integer.parseInt(text);
      } catch (NumberFormatException e) {
        // too large: a type error below
      }
    }
    return fail(Messages.INTEGER, key, index, errors);
  }

  private static @Nullable Double doubleValue(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isNumeric(text)) {
      double d = Double.parseDouble(text);
      if (!Double.isInfinite(d)) {
        return d;
      }
    }
    return fail(Messages.NUMERIC, key, index, errors);
  }

  private static @Nullable BigDecimal decimal(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isNumeric(text)) {
      return new BigDecimal(text.startsWith("+") ? text.substring(1) : text);
    }
    return fail(Messages.NUMERIC, key, index, errors);
  }

  private static @Nullable Boolean bool(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.text();
    if (text != null) {
      switch (text.toLowerCase(Locale.ROOT)) {
        case "true", "1", "on", "yes" -> {
          return Boolean.TRUE;
        }
        case "false", "0", "off", "no" -> {
          return Boolean.FALSE;
        }
        default -> {
          // a type error below
        }
      }
    }
    return fail(Messages.BOOLEAN, key, index, errors);
  }

  private static @Nullable Instant instant(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.isString() ? value.text() : null;
    Instant instant = text == null ? null : Dates.parseInstant(text);
    return instant != null ? instant : fail(Messages.DATE, key, index, errors);
  }

  private static @Nullable LocalDate localDate(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.isString() ? value.text() : null;
    LocalDate date = text == null ? null : Dates.parseLocalDate(text);
    return date != null ? date : fail(Messages.DATE, key, index, errors);
  }

  private static @Nullable UUID uuid(
      InputData value, String key, int index, ValidationErrors errors) {
    String text = value.isString() ? value.text() : null;
    return text != null && Formats.isUuid(text)
        ? java.util.UUID.fromString(text)
        : fail(Messages.UUID, key, index, errors);
  }

  /// Reports a type error and returns null.
  static <T> @Nullable T fail(String template, String key, int index, ValidationErrors errors) {
    String k = Bind.key(key, index);
    errors.add(k, Messages.format(template, k));
    return null;
  }
}
