package io.belac.larajava.database.query;

import io.belac.larajava.database.Row;
import io.belac.larajava.database.RowMapper;
import org.jspecify.annotations.Nullable;

/// Maps rows with another mapper and remembers the key column of the last row, so
/// `chunkById` and `lazyById` know where the next page starts. The key's position is found on
/// the first row and reused for every later row and page; reading it per row is one array
/// read of a value the driver already holds.
final class KeyedMapper<T extends @Nullable Object> implements RowMapper<T> {

  private RowMapper<T> mapper;
  private final String keyColumn;
  private int index = -1;
  private @Nullable Object lastKey;

  /// `keyColumn` is the result column's name: `posts.id` is read as `id`.
  KeyedMapper(RowMapper<T> mapper, String keyColumn) {
    this.mapper = mapper;
    this.keyColumn = keyColumn.substring(keyColumn.lastIndexOf('.') + 1);
  }

  @Override
  public T map(Row row) {
    if (index < 0) {
      index = row.columnIndex(keyColumn);
      if (index < 0) {
        throw new IllegalStateException(
            "paging by '" + keyColumn + "' needs that column in the selected columns");
      }
      // Every page has the same columns, so the inner mapper is bound once for all of them.
      mapper = mapper.bind(row);
    }
    Object key = row.get(index, Object.class);
    if (key == null) {
      throw new IllegalStateException("paging by '" + keyColumn + "' found a NULL key");
    }
    lastKey = key;
    return mapper.map(row);
  }

  /// The key of the last row mapped.
  @Nullable Object lastKey() {
    return lastKey;
  }
}
