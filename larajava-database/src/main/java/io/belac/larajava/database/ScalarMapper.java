package io.belac.larajava.database;

import io.belac.larajava.ValueBased;

/// Maps the first column to a scalar type. `NULL` is an error; read nullable values with a
/// [RowMapper] and [Row#get(int, Class)].
@ValueBased
record ScalarMapper<T>(Class<T> type, ValueKind kind) implements RowMapper<T> {

  @Override
  public T map(Row row) {
    Object v = row.value(0, kind, type);
    if (v == null) {
      throw new IllegalStateException(
          "column '" + row.columnName(0) + "' is NULL, so it cannot be read as "
              + type.getSimpleName() + "; use a RowMapper with row.get(0, type) for NULLs");
    }
    @SuppressWarnings("unchecked")
    T t = (T) v;
    return t;
  }
}
