package dev.seroni.database.sql;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.database.MultipleRowsException;
import dev.seroni.database.NotFoundException;
import dev.seroni.database.Row;
import dev.seroni.database.RowMapper;
import dev.seroni.database.model.ModelQueryLog;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// Runtime helpers invoked by `seroni-processor`-generated `@SqlQueries` implementations.
public final class SqlSupport {

  public static final RowMapper<Row> ROW_MAPPER = row -> row;
  public static final RowMapper<Long> LONG_MAPPER = row -> row.longValue(0);
  public static final RowMapper<Integer> INT_MAPPER = row -> row.intValue(0);
  public static final RowMapper<Double> DOUBLE_MAPPER = row -> row.doubleValue(0);
  public static final RowMapper<Boolean> BOOLEAN_MAPPER = row -> row.bool(0);
  public static final RowMapper<String> STRING_MAPPER = row -> row.string(0);
  public static final RowMapper<BigDecimal> DECIMAL_MAPPER = row -> row.decimal(0);
  public static final RowMapper<Instant> INSTANT_MAPPER = row -> row.instant(0);
  public static final RowMapper<LocalDate> LOCAL_DATE_MAPPER = row -> row.localDate(0);
  public static final RowMapper<LocalDateTime> LOCAL_DATE_TIME_MAPPER =
      row -> row.localDateTime(0);
  public static final RowMapper<UUID> UUID_MAPPER = row -> row.uuid(0);
  public static final RowMapper<byte[]> BYTES_MAPPER = row -> row.bytes(0);

  private SqlSupport() {}

  /// Wraps a [Collection] parameter in [DB#in(Collection)] for `IN (:ids)` expansion; returns
  /// scalar values unchanged.
  public static @Nullable Object bind(@Nullable Object value) {
    if (value instanceof Collection<?> col) {
      return DB.in(col);
    }
    return value;
  }

  /// Runs a query and returns all rows mapped by `mapper`.
  public static <T extends @Nullable Object> List<T> selectList(
      Database db, RowMapper<T> mapper, String sql, @Nullable Object... args) {
    ModelQueryLog.recordStatement(sql);
    return db.select(mapper, sql, args);
  }

  /// Runs a query and returns its sole row; throws [NotFoundException] when empty or
  /// [MultipleRowsException] when more than one row is returned.
  public static <T> T selectOne(
      Database db, RowMapper<T> mapper, String sql, @Nullable Object... args) {
    List<T> rows = selectList(db, mapper, sql, args);
    if (rows.isEmpty()) {
      throw new NotFoundException();
    }
    if (rows.size() > 1) {
      throw new MultipleRowsException();
    }
    return rows.getFirst();
  }

  /// Runs a query and returns the sole row wrapped in [Optional], throwing
  /// [MultipleRowsException] if more than one row matches.
  public static <T> Optional<T> selectOptional(
      Database db, RowMapper<T> mapper, String sql, @Nullable Object... args) {
    List<T> rows = selectList(db, mapper, sql, args);
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    if (rows.size() > 1) {
      throw new MultipleRowsException();
    }
    return Optional.ofNullable(rows.getFirst());
  }

  /// Runs a query and returns the sole row or `null` when empty, throwing
  /// [MultipleRowsException] if more than one row matches.
  public static <T> @Nullable T selectNullable(
      Database db, RowMapper<T> mapper, String sql, @Nullable Object... args) {
    return selectOptional(db, mapper, sql, args).orElse(null);
  }

  /// Runs a query and returns a [Stream] of mapped rows.
  public static <T extends @Nullable Object> Stream<T> selectStream(
      Database db, RowMapper<T> mapper, String sql, @Nullable Object... args) {
    ModelQueryLog.recordStatement(sql);
    return db.cursor(mapper, sql, args);
  }

  /// Executes an `INSERT`, `UPDATE`, or `DELETE` statement and returns rows affected.
  public static long execute(Database db, String sql, @Nullable Object... args) {
    ModelQueryLog.recordStatement(sql);
    return db.exec(sql, args).rowsAffected();
  }

  /// Executes an `INSERT`, `UPDATE`, or `DELETE` statement and returns rows affected as `int`.
  public static int executeInt(Database db, String sql, @Nullable Object... args) {
    return Math.toIntExact(execute(db, sql, args));
  }

  /// Converts a database string value to an enum constant (or `null` when absent).
  public static <E extends Enum<E>> @Nullable E enumOrNull(
      Class<E> type, @Nullable String value) {
    return value == null ? null : Enum.valueOf(type, value);
  }

  /// Converts a non-null database string value to an enum constant.
  public static <E extends Enum<E>> E enumRequired(
      Class<E> type, @Nullable String value, String column) {
    if (value == null) {
      throw new IllegalStateException("column '" + column + "' is NULL for non-nullable enum " + type.getSimpleName());
    }
    return Enum.valueOf(type, value);
  }

  /// Finds `column` in `first` by name, throwing [IllegalStateException] with context if missing.
  public static int requireIndex(Row first, String column, String recordName) {
    int idx = first.columnIndex(column);
    if (idx < 0) {
      throw new IllegalStateException(
          "SQL result for " + recordName + " is missing column '" + column + "'");
    }
    return idx;
  }
}
