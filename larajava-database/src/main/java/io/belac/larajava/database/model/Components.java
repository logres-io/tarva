package io.belac.larajava.database.model;

import io.belac.larajava.crypt.Crypt;
import io.belac.larajava.crypt.DecryptException;
import io.belac.larajava.crypt.Decrypted;
import io.belac.larajava.crypt.Encrypted;
import io.belac.larajava.database.Row;
import io.belac.larajava.hash.Hash;
import io.belac.larajava.hash.Password;
import io.belac.larajava.hash.PasswordHash;
import io.belac.larajava.json.Json;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JavaType;

/// Conversions the generated `<Name>_` classes call, so they stay short. Each takes the name of
/// the column or component, for the error message.
public final class Components {

  private Components() {}

  /// The position of `column` in a result, for a generated `<Name>_Rows`; an
  /// [IllegalStateException] naming the model when the result lacks it.
  public static int index(Row row, String column, Class<?> model) {
    int index = row.columnIndex(column);
    if (index < 0) {
      throw new IllegalStateException(
          model.getSimpleName() + " needs column '" + column + "', which the result does not have");
    }
    return index;
  }

  /// A whole number (`Long`, `Integer`, `Short` or `Byte`) as a `long`.
  public static long longValue(@Nullable Object value, String name) {
    return switch (value) {
      case Long n -> n;
      case Integer n -> n;
      case Short n -> n;
      case Byte n -> n;
      case null -> throw notNull(name);
      default -> throw wrongType(name, "long", value);
    };
  }

  /// A `long` key: a whole number, or 0 (not saved) for null.
  public static long longOrZero(@Nullable Object value, String name) {
    return value == null ? 0L : longValue(value, name);
  }

  public static @Nullable Long longOrNull(@Nullable Object value, String name) {
    return value == null ? null : longValue(value, name);
  }

  /// A whole number that fits an `int`.
  public static int intValue(@Nullable Object value, String name) {
    long n = longValue(value, name);
    if (n != (int) n) {
      throw new IllegalArgumentException("'" + name + "' does not fit an int");
    }
    return (int) n;
  }

  public static @Nullable Integer intOrNull(@Nullable Object value, String name) {
    return value == null ? null : intValue(value, name);
  }

  /// Any number as a `double`.
  public static double doubleValue(@Nullable Object value, String name) {
    return switch (value) {
      case Number n -> n.doubleValue();
      case null -> throw notNull(name);
      default -> throw wrongType(name, "double", value);
    };
  }

  public static @Nullable Double doubleOrNull(@Nullable Object value, String name) {
    return value == null ? null : doubleValue(value, name);
  }

  /// Any number as a `BigDecimal`: whole numbers exactly, others by their decimal string.
  public static BigDecimal decimalValue(@Nullable Object value, String name) {
    return switch (value) {
      case BigDecimal d -> d;
      case Long n -> BigDecimal.valueOf(n);
      case Integer n -> BigDecimal.valueOf(n);
      case Short n -> BigDecimal.valueOf(n);
      case Byte n -> BigDecimal.valueOf(n);
      case BigInteger n -> new BigDecimal(n);
      case Number n -> new BigDecimal(n.toString());
      case null -> throw notNull(name);
      default -> throw wrongType(name, "BigDecimal", value);
    };
  }

  /// [#decimalValue] for a nullable column.
  public static @Nullable BigDecimal decimalOrNull(@Nullable Object value, String name) {
    return value == null ? null : decimalValue(value, name);
  }

  public static boolean boolValue(@Nullable Object value, String name) {
    return switch (value) {
      case Boolean b -> b;
      case null -> throw notNull(name);
      default -> throw wrongType(name, "boolean", value);
    };
  }

  public static @Nullable Boolean boolOrNull(@Nullable Object value, String name) {
    return value == null ? null : boolValue(value, name);
  }

  /// An enum constant, or its name.
  public static <E extends Enum<E>> E enumValue(@Nullable Object value, Class<E> type, String name) {
    if (value instanceof String s) {
      try {
        return Enum.valueOf(type, s);
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(
            "'" + name + "': " + type.getSimpleName() + " has no constant of that name", e);
      }
    }
    return required(value, type, name);
  }

  public static <E extends Enum<E>> @Nullable E enumOrNull(
      @Nullable Object value, Class<E> type, String name) {
    return value == null ? null : enumValue(value, type, name);
  }

  /// `value` as a `type`, not null.
  public static <V> V required(@Nullable Object value, Class<V> type, String name) {
    if (value == null) {
      throw notNull(name);
    }
    if (!type.isInstance(value)) {
      throw wrongType(name, type.getSimpleName(), value);
    }
    return type.cast(value);
  }

  /// `value` as a `type`, or null.
  public static <V> @Nullable V nullable(@Nullable Object value, Class<V> type, String name) {
    return value == null ? null : required(value, type, name);
  }

  /// A `List` of related models, or null. The elements are not checked one by one: the list
  /// must hold `type` only.
  public static <E> @Nullable List<E> list(@Nullable Object value, Class<E> type, String name) {
    if (value == null) {
      return null;
    }
    if (!(value instanceof List<?> list)) {
      throw wrongType(name, "List<" + type.getSimpleName() + ">", value);
    }
    @SuppressWarnings("unchecked")
    List<E> typed = (List<E>) list;
    return typed;
  }

  // ---- Encrypted & PasswordHash columns --------------------------------------------------

  public static Encrypted<String> readEncryptedString(Row row, int index, String column) {
    String cipher = row.string(index);
    return decryptString(cipher, column);
  }

  public static @Nullable Encrypted<String> readEncryptedStringOrNull(
      Row row, int index, String column) {
    String cipher = row.stringOrNull(index);
    return cipher == null ? null : decryptString(cipher, column);
  }

  private static Encrypted<String> decryptString(String cipher, String column) {
    try {
      Decrypted d = Crypt.decryptStringResult(cipher);
      return new Encrypted<>(d.value(), d.usesPreviousKey());
    } catch (DecryptException e) {
      throw new DecryptException("failed to decrypt column '" + column + "'", e);
    }
  }

  public static <V> Encrypted<V> readEncryptedJson(
      Row row, int index, Class<V> type, String column) {
    String cipher = row.string(index);
    return decryptJson(cipher, type, column);
  }

  public static <V> @Nullable Encrypted<V> readEncryptedJsonOrNull(
      Row row, int index, Class<V> type, String column) {
    String cipher = row.stringOrNull(index);
    return cipher == null ? null : decryptJson(cipher, type, column);
  }

  private static <V> Encrypted<V> decryptJson(String cipher, Class<V> type, String column) {
    try {
      Decrypted d = Crypt.decryptStringResult(cipher);
      V value = Json.read(d.value().getBytes(StandardCharsets.UTF_8), type);
      return new Encrypted<>(value, d.usesPreviousKey());
    } catch (DecryptException | JacksonException e) {
      throw new DecryptException("failed to decrypt column '" + column + "'", e);
    }
  }

  public static PasswordHash readPasswordHash(Row row, int index) {
    return PasswordHash.of(row.string(index));
  }

  public static @Nullable PasswordHash readPasswordHashOrNull(Row row, int index) {
    String raw = row.stringOrNull(index);
    return raw == null ? null : PasswordHash.of(raw);
  }

  public static Encrypted<String> encryptedString(@Nullable Object value, String column) {
    if (value == null) {
      throw notNull(column);
    }
    if (value instanceof Encrypted<?> e) {
      if (e.value() instanceof String s) {
        return Encrypted.of(s);
      }
      throw wrongType(column, "Encrypted<String>", e.value());
    }
    if (value instanceof String s) {
      return Encrypted.of(s);
    }
    throw wrongType(column, "Encrypted<String> or String", value);
  }

  public static @Nullable Encrypted<String> encryptedStringOrNull(
      @Nullable Object value, String column) {
    return value == null ? null : encryptedString(value, column);
  }

  public static <V> Encrypted<V> encryptedJson(
      @Nullable Object value, Class<V> type, String column) {
    if (value == null) {
      throw notNull(column);
    }
    if (value instanceof Encrypted<?> e) {
      if (type.isInstance(e.value())) {
        return Encrypted.of(type.cast(e.value()));
      }
      throw wrongType(column, "Encrypted<" + type.getSimpleName() + ">", e.value());
    }
    if (type.isInstance(value)) {
      return Encrypted.of(type.cast(value));
    }
    throw wrongType(
        column, "Encrypted<" + type.getSimpleName() + "> or " + type.getSimpleName(), value);
  }

  public static <V> @Nullable Encrypted<V> encryptedJsonOrNull(
      @Nullable Object value, Class<V> type, String column) {
    return value == null ? null : encryptedJson(value, type, column);
  }

  public static PasswordHash passwordHashValue(@Nullable Object value, String column) {
    if (value == null) {
      throw notNull(column);
    }
    if (value instanceof PasswordHash h) {
      return h;
    }
    if (value instanceof Password p) {
      return Hash.make(p);
    }
    if (value instanceof String s) {
      return PasswordHash.of(s);
    }
    throw wrongType(column, "PasswordHash, Password or String", value);
  }

  public static @Nullable PasswordHash passwordHashOrNull(@Nullable Object value, String column) {
    return value == null ? null : passwordHashValue(value, column);
  }

  public static @Nullable String encodeEncryptedString(@Nullable Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof Encrypted<?> e && e.value() instanceof String s) {
      return Crypt.encryptString(s);
    }
    if (value instanceof String s) {
      return Crypt.encryptString(s);
    }
    throw wrongType("encrypted", "Encrypted<String> or String", value);
  }

  public static @Nullable String encodeEncryptedJson(@Nullable Object value) {
    if (value == null) {
      return null;
    }
    Object plain = value instanceof Encrypted<?> e ? e.value() : value;
    return Crypt.encryptString(Json.string(plain));
  }

  public static @Nullable String encodePasswordHash(@Nullable Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof PasswordHash h) {
      return h.value();
    }
    if (value instanceof Password p) {
      return Hash.make(p).value();
    }
    if (value instanceof String s) {
      return s;
    }
    throw wrongType("password", "PasswordHash, Password or String", value);
  }

  public static boolean usesPreviousKey(@Nullable Object value) {
    return value instanceof Encrypted<?> e && e.usesPreviousKey();
  }

  // ---- Plain @JsonColumn helpers ---------------------------------------------------------

  public static @Nullable String encodeJson(@Nullable Object value) {
    return value == null ? null : Json.string(value);
  }

  public static <V> V readJson(Row row, int index, Class<V> type, String column) {
    String raw = row.string(index);
    return decodeJson(raw, type, column);
  }

  public static <V> @Nullable V readJsonOrNull(Row row, int index, Class<V> type, String column) {
    String raw = row.stringOrNull(index);
    return raw == null ? null : decodeJson(raw, type, column);
  }

  private static <V> V decodeJson(String raw, Class<V> type, String column) {
    try {
      return Json.read(raw.getBytes(StandardCharsets.UTF_8), type);
    } catch (JacksonException e) {
      throw new IllegalStateException("failed to parse JSON column '" + column + "'", e);
    }
  }

  public static <E> List<E> readJsonList(Row row, int index, Class<E> elementType, String column) {
    String raw = row.string(index);
    return decodeJsonList(raw, elementType, column);
  }

  public static <E> @Nullable List<E> readJsonListOrNull(
      Row row, int index, Class<E> elementType, String column) {
    String raw = row.stringOrNull(index);
    return raw == null ? null : decodeJsonList(raw, elementType, column);
  }

  private static <E> List<E> decodeJsonList(String raw, Class<E> elementType, String column) {
    try {
      JavaType jt = Json.mapper().getTypeFactory().constructCollectionType(List.class, elementType);
      return Json.mapper().readValue(raw, jt);
    } catch (JacksonException e) {
      throw new IllegalStateException("failed to parse JSON list column '" + column + "'", e);
    }
  }

  public static <V> Map<String, V> readJsonMap(
      Row row, int index, Class<V> valueType, String column) {
    String raw = row.string(index);
    return decodeJsonMap(raw, valueType, column);
  }

  public static <V> @Nullable Map<String, V> readJsonMapOrNull(
      Row row, int index, Class<V> valueType, String column) {
    String raw = row.stringOrNull(index);
    return raw == null ? null : decodeJsonMap(raw, valueType, column);
  }

  private static <V> Map<String, V> decodeJsonMap(String raw, Class<V> valueType, String column) {
    try {
      JavaType jt = Json.mapper().getTypeFactory()
          .constructMapType(Map.class, String.class, valueType);
      return Json.mapper().readValue(raw, jt);
    } catch (JacksonException e) {
      throw new IllegalStateException("failed to parse JSON map column '" + column + "'", e);
    }
  }

  @SuppressWarnings("unchecked")
  public static <E> List<E> jsonList(@Nullable Object value, Class<E> elementType, String name) {
    if (value == null) {
      throw notNull(name);
    }
    if (value instanceof List<?> list) {
      return (List<E>) list;
    }
    throw wrongType(name, "List<" + elementType.getSimpleName() + ">", value);
  }

  public static <E> @Nullable List<E> jsonListOrNull(
      @Nullable Object value, Class<E> elementType, String name) {
    return value == null ? null : jsonList(value, elementType, name);
  }

  @SuppressWarnings("unchecked")
  public static <V> Map<String, V> jsonMap(
      @Nullable Object value, Class<V> valueType, String name) {
    if (value == null) {
      throw notNull(name);
    }
    if (value instanceof Map<?, ?> map) {
      return (Map<String, V>) map;
    }
    throw wrongType(name, "Map<String, " + valueType.getSimpleName() + ">", value);
  }

  public static <V> @Nullable Map<String, V> jsonMapOrNull(
      @Nullable Object value, Class<V> valueType, String name) {
    return value == null ? null : jsonMap(value, valueType, name);
  }

  private static IllegalArgumentException notNull(String name) {
    return new IllegalArgumentException("'" + name + "' cannot be null");
  }

  /// Names the types only, never the value.
  private static IllegalArgumentException wrongType(String name, String expected, Object value) {
    return new IllegalArgumentException(
        "'" + name + "' takes a " + expected + ", not a " + value.getClass().getSimpleName());
  }
}
