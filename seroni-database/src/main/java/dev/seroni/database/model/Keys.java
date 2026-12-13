package dev.seroni.database.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// Key and value helpers shared by the model layer.
final class Keys {

  /// The most values one `where … in (…)` binds; larger sets run as several queries.
  static final int CHUNK = 1000;

  private Keys() {}

  /// A key in the form used for grouping: whole numbers become `Long`, so an `int` column
  /// matches a `long` one.
  static @Nullable Object normalize(@Nullable Object value) {
    return switch (value) {
      case Integer n -> (long) n;
      case Short n -> (long) n;
      case Byte n -> (long) n;
      case null, default -> value;
    };
  }

  /// Whether `key` is a saved model's key: not null and not `0`.
  static boolean isSaved(@Nullable Object key) {
    return key != null
        && !(key instanceof Long n && n == 0L)
        && !(key instanceof String s && s.isEmpty());
  }

  /// The key of a saved model, or [IllegalStateException] naming the operation.
  static <T> Object savedKey(ModelMeta<T> meta, T model, String operation) {
    Object key = meta.key(model);
    if (!isSaved(key)) {
      throw new IllegalStateException(
          "cannot " + operation + " a " + meta.type().getSimpleName() + " that is not saved");
    }
    return key;
  }

  /// The class to read `column` of `meta` as from a row: the key type for the key column,
  /// otherwise the class of `sample` (a normalized value), otherwise any object.
  static Class<?> readAs(ModelMeta<?> meta, String column, @Nullable Object sample) {
    if (column.equals(meta.keyColumn())) {
      return switch (meta.keyType()) {
        case UUID -> UUID.class;
        case ULID -> String.class;
        case LONG -> Long.class;
      };
    }
    return sample != null ? sample.getClass() : Object.class;
  }

  /// `values` cut into lists of at most [#CHUNK]; none for no values.
  static <V> List<List<V>> chunks(Collection<V> values) {
    if (values.isEmpty()) {
      return List.of();
    }
    List<V> all = values instanceof List<V> list ? list : new ArrayList<>(values);
    if (all.size() <= CHUNK) {
      return List.of(all);
    }
    List<List<V>> out = new ArrayList<>(all.size() / CHUNK + 1);
    for (int from = 0; from < all.size(); from += CHUNK) {
      out.add(all.subList(from, Math.min(all.size(), from + CHUNK)));
    }
    return out;
  }

  /// Whether a column's current value equals a value given for it, across the forms a caller
  /// may use: any whole number for a `long`, a name for an enum, equal arrays.
  static boolean same(@Nullable Object current, @Nullable Object given) {
    if (current == null || given == null) {
      return current == given;
    }
    if (current instanceof Enum<?> e && given instanceof String name) {
      return e.name().equals(name);
    }
    if (current instanceof byte[] a && given instanceof byte[] b) {
      return Arrays.equals(a, b);
    }
    if (current instanceof Number a && given instanceof Number b) {
      return sameNumber(a, b);
    }
    return current.equals(given);
  }

  private static boolean sameNumber(Number a, Number b) {
    if (isWhole(a) && isWhole(b)) {
      return a.longValue() == b.longValue();
    }
    if (a instanceof BigDecimal || b instanceof BigDecimal) {
      return decimal(a).compareTo(decimal(b)) == 0;
    }
    return Double.compare(a.doubleValue(), b.doubleValue()) == 0;
  }

  /// `current + amount` in the type of `current`, for `increment`.
  static Number add(Number current, Number amount) {
    if (isWhole(current) && isWhole(amount)) {
      return Math.addExact(current.longValue(), amount.longValue());
    }
    if (current instanceof BigDecimal d) {
      return d.add(decimal(amount));
    }
    return current.doubleValue() + amount.doubleValue();
  }

  /// `-amount`, for `decrement`.
  static Number negate(Number amount) {
    return switch (amount) {
      case BigDecimal d -> d.negate();
      case Double d -> -d;
      case Float f -> -f;
      default -> Math.negateExact(amount.longValue());
    };
  }

  private static boolean isWhole(Number n) {
    return n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte;
  }

  private static BigDecimal decimal(Number n) {
    return n instanceof BigDecimal d ? d : new BigDecimal(n.toString());
  }
}
