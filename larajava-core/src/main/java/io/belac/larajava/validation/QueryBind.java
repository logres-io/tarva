package io.belac.larajava.validation;

import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Request;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Lenient query-string binding helpers called by generated `<QueryInput>_` classes, matching
/// Laravel Rust's `#[laravel::query]`.
public final class QueryBind {

  private QueryBind() {}

  /// Binds a `@QueryInput` record from `request`'s query string, answering 400 only when a
  /// required (non-nullable, non-defaulted) component is missing or invalid. Supports both
  /// repeated keys (`?labels=1&labels=2`) and PHP-style bracket lists (`?labels[]=1&labels[]=2`).
  public static <T extends Record> T from(Request request, Class<T> type) {
    Map<String, List<String>> raw = request.queryMap();
    if (raw.isEmpty()) {
      return from(InputData.empty(), type);
    }
    Map<String, List<String>> merged = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> e : raw.entrySet()) {
      String key = e.getKey().endsWith("[]")
          ? e.getKey().substring(0, e.getKey().length() - 2)
          : e.getKey();
      merged.computeIfAbsent(key, k -> new ArrayList<>()).addAll(e.getValue());
    }
    String[] keys = new String[merged.size()];
    InputData[] vals = new InputData[merged.size()];
    int i = 0;
    for (Map.Entry<String, List<String>> e : merged.entrySet()) {
      String key = e.getKey();
      List<String> list = e.getValue();
      keys[i] = key;
      if (list.size() == 1) {
        vals[i] = InputData.string(list.getFirst(), key);
      } else {
        InputData[] items = new InputData[list.size()];
        for (int j = 0; j < list.size(); j++) {
          items[j] = InputData.string(list.get(j), key);
        }
        vals[i] = InputData.list(items, items.length);
      }
      i++;
    }
    return from(InputData.object(keys, vals, i), type);
  }

  public static <T extends Record> T from(InputData data, Class<T> type) {
    InputMeta<T> meta = InputMeta.of(type);
    InputData prepared = meta.hasTransforms() ? meta.transform(data) : data;
    ValidationErrors errors = new ValidationErrors();
    T bound = meta.bind(prepared, errors);
    errors.reportMissing();
    if (!errors.isEmpty()) {
      String first = errors.first();
      throw HttpException.badRequest(first == null ? "Invalid query parameters." : first);
    }
    return bound;
  }

  /// Lenient `@Nullable` parameter: returns `null` when missing, blank or invalid (never errors).
  public static <T> @Nullable T lenientNullable(InputData data, String name, Converter<T> type) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      return null;
    }
    return type.convert(value, name, -1, ValidationErrors.DISCARD);
  }

  /// Lenient parameter with fallback default: returns `fallback` when missing, blank or invalid.
  public static <T> T lenientDefault(InputData data, String name, Converter<T> type, T fallback) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      return fallback;
    }
    T out = type.convert(value, name, -1, ValidationErrors.DISCARD);
    return out == null ? fallback : out;
  }

  public static long lenientLong(InputData data, String name, long fallback) {
    Long parsed = lenientNullable(data, name, Convert.LONG);
    return parsed == null ? fallback : parsed;
  }

  public static int lenientInt(InputData data, String name, int fallback) {
    Integer parsed = lenientNullable(data, name, Convert.INTEGER);
    return parsed == null ? fallback : parsed;
  }

  public static double lenientDouble(InputData data, String name, double fallback) {
    Double parsed = lenientNullable(data, name, Convert.DOUBLE);
    return parsed == null ? fallback : parsed;
  }

  public static boolean lenientBool(InputData data, String name, boolean fallback) {
    Boolean parsed = lenientNullable(data, name, Convert.BOOLEAN);
    return parsed == null ? fallback : parsed;
  }

  /// Lenient list parameter: keeps every valid item and drops bad items (or returns empty list).
  public static <T> List<T> lenientList(InputData data, String name, Converter<T> element) {
    InputData value = data.get(name);
    if (value == null || value.isNull()) {
      return List.of();
    }
    if (value.isList()) {
      List<T> out = new ArrayList<>(value.size());
      for (int i = 0; i < value.size(); i++) {
        InputData item = value.item(i);
        if (item != null && !item.isNull()) {
          T converted = element.convert(item, name, i, ValidationErrors.DISCARD);
          if (converted != null) {
            out.add(converted);
          }
        }
      }
      return Collections.unmodifiableList(out);
    }
    // Single query value (?labels=7) treated as a one-element list when valid.
    T single = element.convert(value, name, -1, ValidationErrors.DISCARD);
    return single == null ? List.of() : List.of(single);
  }
}
