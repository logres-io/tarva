package io.belac.larajava.database;

import org.jspecify.annotations.Nullable;

/// Turns the current row of a result into a value. The [Row] is only valid during the call;
/// keep [Row#detach()] if it must outlive it.
@FunctionalInterface
public interface RowMapper<T extends @Nullable Object> {

  T map(Row row);

  /// A mapper prepared for a result with this row's columns, used for every row of that result.
  /// Mappers that look columns up by name override this to do the lookup once; the default is
  /// the mapper itself.
  default RowMapper<T> bind(Row first) {
    return this;
  }

  /// The mapper `select(type, …)` uses: detached rows for `Row.class`, the first column for a
  /// scalar type (`String`, `Long`, `Instant`, an enum, …), and the canonical constructor for a
  /// record. Resolved once per class.
  static <T> RowMapper<T> of(Class<T> type) {
    return MapperCache.of(type);
  }
}
