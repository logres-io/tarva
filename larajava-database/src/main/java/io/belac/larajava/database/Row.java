package io.belac.larajava.database;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// The current row of a result, read by column name or by 0-based index.
///
/// A row handed to a [RowMapper] or a `selectEach` action reads straight from the driver and is
/// only valid during that call. [#detach()] copies it when it must be kept.
///
/// Reading by name looks the column up on each call; a mapper that reads many rows finds the
/// indexes once ([RowMapper#bind(Row)]) and reads by index. The primitive getters by index
/// (`longValue`, `intValue`, `doubleValue`, `bool`) read the driver's primitive without boxing
/// when the column's SQL type allows it.
///
/// Getters without `OrNull` throw [IllegalStateException] when the value is `NULL`; a column
/// that is not in the result is an [IllegalArgumentException]. Dates and times are UTC.
public abstract class Row {

  protected Row() {}

  /// Creates an immutable detached [Row] from pre-copied column names and values.
  public static Row detached(String[] names, @Nullable Object[] values) {
    return new DetachedRow(names, values);
  }

  /// The number of columns.
  public abstract int columnCount();

  /// The label of the column at a 0-based index.
  public abstract String columnName(int index);

  /// A copy of this row that stays valid after the query ends.
  public abstract Row detach();

  /// The driver's value at `index`, unconverted.
  protected abstract @Nullable Object raw(int index);

  /// The 0-based index of a column, or -1. Matches exactly first, then ignoring case.
  public int columnIndex(String column) {
    int n = columnCount();
    for (int i = 0; i < n; i++) {
      if (columnName(i).equals(column)) {
        return i;
      }
    }
    for (int i = 0; i < n; i++) {
      if (columnName(i).equalsIgnoreCase(column)) {
        return i;
      }
    }
    return -1;
  }

  /// Whether the result has `column`.
  public boolean has(String column) {
    return columnIndex(column) >= 0;
  }

  /// Whether the value of `column` is `NULL`.
  public boolean isNull(String column) {
    return raw(index(column)) == null;
  }

  /// Whether the value at `index` is `NULL`.
  public boolean isNull(int index) {
    return raw(at(index)) == null;
  }

  /// The value of a column as `type`: any type `select` can map to a scalar, such as `String`,
  /// `Long`, `long`, `Boolean`, `BigDecimal`, `Instant`, `LocalDate`, `UUID`, `byte[]` or an
  /// enum. Null when the value is `NULL`.
  public <T> @Nullable T get(String column, Class<T> type) {
    return get(index(column), type);
  }

  /// [#get(String, Class)] by 0-based index.
  public <T> @Nullable T get(int index, Class<T> type) {
    ValueKind kind = ValueKind.of(type);
    if (kind == ValueKind.UNSUPPORTED) {
      throw new IllegalArgumentException("cannot read a column as " + type.getName());
    }
    @SuppressWarnings("unchecked")
    T value = (T) value(at(index), kind, type);
    return value;
  }

  /// The driver's value as is.
  public @Nullable Object object(String column) {
    return raw(index(column));
  }

  /// The driver's value at `index` as is.
  public @Nullable Object object(int index) {
    return raw(at(index));
  }

  // ---- By name ---------------------------------------------------------------------------

  /// A text column.
  public String string(String column) {
    return string(index(column));
  }

  /// A text column, or null.
  public @Nullable String stringOrNull(String column) {
    return stringOrNull(index(column));
  }

  /// A whole number.
  public long longValue(String column) {
    return readLong(index(column));
  }

  /// A whole number, or null.
  public @Nullable Long longOrNull(String column) {
    return readLongOrNull(index(column));
  }

  /// A whole number that fits an `int`.
  public int intValue(String column) {
    return intValue(index(column));
  }

  /// A whole number that fits an `int`, or null.
  public @Nullable Integer intOrNull(String column) {
    return intOrNull(index(column));
  }

  /// A number as a `double`.
  public double doubleValue(String column) {
    return readDouble(index(column));
  }

  /// A number as a `double`, or null.
  public @Nullable Double doubleOrNull(String column) {
    return readDoubleOrNull(index(column));
  }

  /// A boolean (also from `0`/`1` and `"true"`/`"false"`).
  public boolean bool(String column) {
    return readBool(index(column));
  }

  /// A boolean, or null.
  public @Nullable Boolean boolOrNull(String column) {
    return readBoolOrNull(index(column));
  }

  /// An exact decimal.
  public BigDecimal decimal(String column) {
    return decimal(index(column));
  }

  /// An exact decimal, or null.
  public @Nullable BigDecimal decimalOrNull(String column) {
    return decimalOrNull(index(column));
  }

  /// A timestamp, in UTC.
  public Instant instant(String column) {
    return instant(index(column));
  }

  /// A timestamp, in UTC, or null.
  public @Nullable Instant instantOrNull(String column) {
    return instantOrNull(index(column));
  }

  /// A date.
  public LocalDate localDate(String column) {
    return localDate(index(column));
  }

  /// A date, or null.
  public @Nullable LocalDate localDateOrNull(String column) {
    return localDateOrNull(index(column));
  }

  /// A date and time without a zone.
  public LocalDateTime localDateTime(String column) {
    return localDateTime(index(column));
  }

  /// A date and time without a zone, or null.
  public @Nullable LocalDateTime localDateTimeOrNull(String column) {
    return localDateTimeOrNull(index(column));
  }

  /// A UUID, from text or 16 bytes.
  public UUID uuid(String column) {
    return uuid(index(column));
  }

  /// A UUID, or null.
  public @Nullable UUID uuidOrNull(String column) {
    return uuidOrNull(index(column));
  }

  /// Binary data.
  public byte[] bytes(String column) {
    return bytes(index(column));
  }

  /// Binary data, or null.
  public byte @Nullable [] bytesOrNull(String column) {
    return bytesOrNull(index(column));
  }

  /// An enum column, stored by `name()`.
  public <E extends Enum<E>> E enumValue(String column, Class<E> type) {
    return enumValue(index(column), type);
  }

  /// An enum column, or null.
  public <E extends Enum<E>> @Nullable E enumOrNull(String column, Class<E> type) {
    return enumOrNull(index(column), type);
  }

  // ---- By index --------------------------------------------------------------------------

  /// [#string(String)] by 0-based index.
  public String string(int index) {
    return required(index, ValueKind.STRING, String.class);
  }

  /// [#stringOrNull(String)] by 0-based index.
  public @Nullable String stringOrNull(int index) {
    return (String) value(at(index), ValueKind.STRING, String.class);
  }

  /// A whole number, without boxing when the column is an integer type.
  public long longValue(int index) {
    return readLong(at(index));
  }

  /// [#longOrNull(String)] by 0-based index.
  public @Nullable Long longOrNull(int index) {
    return readLongOrNull(at(index));
  }

  /// A whole number that fits an `int`, without boxing when the column is an integer type.
  public int intValue(int index) {
    return toInt(index, readLong(at(index)));
  }

  /// [#intOrNull(String)] by 0-based index.
  public @Nullable Integer intOrNull(int index) {
    Long v = readLongOrNull(at(index));
    return v == null ? null : toInt(index, v);
  }

  /// A number as a `double`, without boxing when the column is a numeric type.
  public double doubleValue(int index) {
    return readDouble(at(index));
  }

  /// [#doubleOrNull(String)] by 0-based index.
  public @Nullable Double doubleOrNull(int index) {
    return readDoubleOrNull(at(index));
  }

  /// A boolean, without boxing when the column is a boolean or integer type.
  public boolean bool(int index) {
    return readBool(at(index));
  }

  /// [#boolOrNull(String)] by 0-based index.
  public @Nullable Boolean boolOrNull(int index) {
    return readBoolOrNull(at(index));
  }

  /// [#decimal(String)] by 0-based index.
  public BigDecimal decimal(int index) {
    return required(index, ValueKind.DECIMAL, BigDecimal.class);
  }

  /// [#decimalOrNull(String)] by 0-based index.
  public @Nullable BigDecimal decimalOrNull(int index) {
    return (BigDecimal) value(at(index), ValueKind.DECIMAL, BigDecimal.class);
  }

  /// [#instant(String)] by 0-based index.
  public Instant instant(int index) {
    return required(index, ValueKind.INSTANT, Instant.class);
  }

  /// [#instantOrNull(String)] by 0-based index.
  public @Nullable Instant instantOrNull(int index) {
    return (Instant) value(at(index), ValueKind.INSTANT, Instant.class);
  }

  /// [#localDate(String)] by 0-based index.
  public LocalDate localDate(int index) {
    return required(index, ValueKind.LOCAL_DATE, LocalDate.class);
  }

  /// [#localDateOrNull(String)] by 0-based index.
  public @Nullable LocalDate localDateOrNull(int index) {
    return (LocalDate) value(at(index), ValueKind.LOCAL_DATE, LocalDate.class);
  }

  /// [#localDateTime(String)] by 0-based index.
  public LocalDateTime localDateTime(int index) {
    return required(index, ValueKind.LOCAL_DATE_TIME, LocalDateTime.class);
  }

  /// [#localDateTimeOrNull(String)] by 0-based index.
  public @Nullable LocalDateTime localDateTimeOrNull(int index) {
    return (LocalDateTime) value(at(index), ValueKind.LOCAL_DATE_TIME, LocalDateTime.class);
  }

  /// [#uuid(String)] by 0-based index.
  public UUID uuid(int index) {
    return required(index, ValueKind.UUID, UUID.class);
  }

  /// [#uuidOrNull(String)] by 0-based index.
  public @Nullable UUID uuidOrNull(int index) {
    return (UUID) value(at(index), ValueKind.UUID, UUID.class);
  }

  /// [#bytes(String)] by 0-based index.
  public byte[] bytes(int index) {
    return required(index, ValueKind.BYTES, byte[].class);
  }

  /// [#bytesOrNull(String)] by 0-based index.
  public byte @Nullable [] bytesOrNull(int index) {
    return (byte[]) value(at(index), ValueKind.BYTES, byte[].class);
  }

  /// An enum column, stored by `name()`.
  public <E extends Enum<E>> E enumValue(int index, Class<E> type) {
    return required(index, ValueKind.ENUM, type);
  }

  /// [#enumOrNull(String, Class)] by 0-based index.
  public <E extends Enum<E>> @Nullable E enumOrNull(int index, Class<E> type) {
    return type.cast(value(at(index), ValueKind.ENUM, type));
  }

  // ---- Primitive reads, which a driver-backed row overrides to skip boxing ----------------

  protected long readLong(int index) {
    return (Long) nonNull(index, value(index, ValueKind.LONG, Long.class));
  }

  protected @Nullable Long readLongOrNull(int index) {
    return (Long) value(index, ValueKind.LONG, Long.class);
  }

  protected double readDouble(int index) {
    return (Double) nonNull(index, value(index, ValueKind.DOUBLE, Double.class));
  }

  protected @Nullable Double readDoubleOrNull(int index) {
    return (Double) value(index, ValueKind.DOUBLE, Double.class);
  }

  protected boolean readBool(int index) {
    return (Boolean) nonNull(index, value(index, ValueKind.BOOLEAN, Boolean.class));
  }

  protected @Nullable Boolean readBoolOrNull(int index) {
    return (Boolean) value(index, ValueKind.BOOLEAN, Boolean.class);
  }

  // ---- Helpers ---------------------------------------------------------------------------

  private <T> T required(int index, ValueKind kind, Class<T> type) {
    return type.cast(nonNull(index, value(at(index), kind, type)));
  }

  private Object nonNull(int index, @Nullable Object value) {
    if (value == null) {
      throw nullColumn(index);
    }
    return value;
  }

  protected final IllegalStateException nullColumn(int index) {
    return new IllegalStateException("column '" + columnName(index) + "' is NULL");
  }

  /// The message names the column and the type, never the value.
  protected final IllegalStateException unreadable(int index, String type, @Nullable Throwable cause) {
    return new IllegalStateException(
        "column '" + columnName(index) + "' cannot be read as " + type, cause);
  }

  private int toInt(int index, long value) {
    if (value != (int) value) {
      throw unreadable(index, "Integer", null);
    }
    return (int) value;
  }

  private int index(String column) {
    int i = columnIndex(column);
    if (i < 0) {
      throw new IllegalArgumentException("the result has no column '" + column + "'");
    }
    return i;
  }

  private int at(int index) {
    if (index < 0 || index >= columnCount()) {
      throw new IllegalArgumentException(
          "column index " + index + " is out of range: the result has " + columnCount());
    }
    return index;
  }

  /// The value at `index` converted to `kind`; enums by name into `type`.
  @Nullable Object value(int index, ValueKind kind, Class<?> type) {
    Object raw = raw(index);
    try {
      Object v = kind.convert(raw);
      return kind == ValueKind.ENUM && v != null ? enumConstant(type, (String) v) : v;
    } catch (QueryException e) {
      throw e;
    } catch (RuntimeException e) {
      throw unreadable(index, type.getSimpleName(), e);
    }
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  private static Object enumConstant(Class<?> type, String name) {
    return Enum.valueOf((Class) type, name);
  }

  /// Names the columns only, never the values.
  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder("Row[");
    for (int i = 0; i < columnCount(); i++) {
      sb.append(i == 0 ? "" : ", ").append(columnName(i));
    }
    return sb.append(']').toString();
  }
}
