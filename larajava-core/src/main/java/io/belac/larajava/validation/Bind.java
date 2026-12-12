package io.belac.larajava.validation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// The reads the generated `<Name>_.bind` methods are made of, one call per component.
///
/// Each takes the object being bound, the key prefix of that object (`""` at the top,
/// `author.` or `items.0.` below), the field's name and the errors. A wrong type is reported
/// and the component gets a placeholder. An absent or null value of a non-nullable component
/// gets a placeholder too (`""`, `0`, `false`, an empty list) and is recorded as missing: if no
/// rule reports anything for that field, validation reports `The x field is required.`, so a
/// valid input never holds an invented value.
public final class Bind {

  /// The placeholder of a missing `UUID`.
  public static final UUID NIL_UUID = new UUID(0L, 0L);

  private Bind() {}

  /// A non-nullable component.
  public static <T> T required(
      InputData data, String prefix, String name, Converter<T> type, T placeholder,
      ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      errors.markMissing(key(prefix, name));
      return placeholder;
    }
    T out = type.convert(value, key(prefix, name), -1, errors);
    return out == null ? placeholder : out;
  }

  /// A `@Nullable` component: null when absent, null, or of the wrong type.
  public static <T> @Nullable T nullable(
      InputData data, String prefix, String name, Converter<T> type, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      return null;
    }
    return type.convert(value, key(prefix, name), -1, errors);
  }

  /// A `Sometimes<T>`: absent, or present with its value. Sent as null, it is recorded as
  /// missing (use [#sometimesNullable] for `Sometimes<@Nullable T>`).
  public static <T> Sometimes<T> sometimes(
      InputData data, String prefix, String name, Converter<T> type, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null) {
      return Sometimes.absent();
    }
    if (value.isNull()) {
      errors.markMissing(key(prefix, name));
      return Sometimes.of(null);
    }
    return Sometimes.of(type.convert(value, key(prefix, name), -1, errors));
  }

  /// A `Sometimes<@Nullable T>`: absent, sent as null, or present with its value.
  public static <T> Sometimes<T> sometimesNullable(
      InputData data, String prefix, String name, Converter<T> type, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null) {
      return Sometimes.absent();
    }
    if (value.isNull()) {
      return Sometimes.of(null);
    }
    return Sometimes.of(type.convert(value, key(prefix, name), -1, errors));
  }

  /// A nested `@Input` record. When missing, a record of placeholders.
  public static <T> T input(
      InputData data, String prefix, String name, InputMeta<T> meta, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      errors.markMissing(key(prefix, name));
      return meta.bind(InputData.empty(), "", ValidationErrors.DISCARD);
    }
    T out = meta.convert(value, key(prefix, name), -1, errors);
    return out == null ? meta.bind(InputData.empty(), "", ValidationErrors.DISCARD) : out;
  }

  /// A non-nullable `List<T>`. When missing, an empty list.
  public static <T> List<T> list(
      InputData data, String prefix, String name, Converter<T> element, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      errors.markMissing(key(prefix, name));
      return List.of();
    }
    List<T> out = items(value, key(prefix, name), element, errors);
    return out == null ? List.of() : out;
  }

  /// A `@Nullable List<T>`.
  public static <T> @Nullable List<T> listOrNull(
      InputData data, String prefix, String name, Converter<T> element, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      return null;
    }
    return items(value, key(prefix, name), element, errors);
  }

  /// A `long` component, read without boxing. When missing, 0.
  public static long longValue(
      InputData data, String prefix, String name, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      errors.markMissing(key(prefix, name));
      return 0L;
    }
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isInteger(text)) {
      try {
        return Long.parseLong(text);
      } catch (NumberFormatException e) {
        // too large: a type error below
      }
    }
    Convert.fail(Messages.INTEGER, key(prefix, name), -1, errors);
    return 0L;
  }

  /// An `int` component, read without boxing. When missing, 0.
  public static int intValue(InputData data, String prefix, String name, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      errors.markMissing(key(prefix, name));
      return 0;
    }
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isInteger(text)) {
      try {
        return Integer.parseInt(text);
      } catch (NumberFormatException e) {
        // too large: a type error below
      }
    }
    Convert.fail(Messages.INTEGER, key(prefix, name), -1, errors);
    return 0;
  }

  /// A `double` component, read without boxing. When missing, 0.
  public static double doubleValue(
      InputData data, String prefix, String name, ValidationErrors errors) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      errors.markMissing(key(prefix, name));
      return 0.0;
    }
    String text = value.text();
    if (text != null && !value.isBoolean() && Numbers.isNumeric(text)) {
      double d = Double.parseDouble(text);
      if (!Double.isInfinite(d)) {
        return d;
      }
    }
    Convert.fail(Messages.NUMERIC, key(prefix, name), -1, errors);
    return 0.0;
  }

  /// A `boolean` component. When missing, false.
  public static boolean boolValue(
      InputData data, String prefix, String name, ValidationErrors errors) {
    return required(data, prefix, name, Convert.BOOLEAN, Boolean.FALSE, errors);
  }

  /// The items of a list, converted; null (after reporting `must be a list`) when `value` is
  /// not one. A null item is recorded as missing and left out.
  static <T> @Nullable List<T> items(
      InputData value, String key, Converter<T> element, ValidationErrors errors) {
    if (!value.isList()) {
      return Convert.fail(Messages.LIST, key, -1, errors);
    }
    int n = value.size();
    if (n == 0) {
      return List.of();
    }
    List<T> out = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      InputData item = value.item(i);
      if (item == null || item.isNull()) {
        errors.markMissing(key(key, i));
        continue;
      }
      T converted = element.convert(item, key, i, errors);
      if (converted != null) {
        out.add(converted);
      }
    }
    return Collections.unmodifiableList(out);
  }

  /// `prefix + name`, without a copy at the top level.
  static String key(String prefix, String name) {
    return prefix.isEmpty() ? name : prefix.concat(name);
  }

  /// `key.index` for a list item, or `key` when `index` is -1.
  static String key(String key, int index) {
    return index < 0 ? key : key + "." + index;
  }
}
