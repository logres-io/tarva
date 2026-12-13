package io.belac.larajava.database.query;

import io.belac.larajava.database.Row;
import io.belac.larajava.database.RowMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Wraps a [RowMapper] during `cursorPaginate` to capture the cursor column values of the first
/// and last retained rows (ignoring the extra lookahead row at index `pageSize`).
final class CursorMapper<T extends @Nullable Object> implements RowMapper<T> {

  private RowMapper<T> mapper;
  private final List<OrderSpec> orders;
  private final String[] lookupNames;
  private final int[] indexes;
  private final int pageSize;
  private boolean bound;
  private int count;
  private @Nullable Map<String, @Nullable Object> firstParams;
  private @Nullable Map<String, @Nullable Object> lastParams;

  CursorMapper(RowMapper<T> mapper, List<OrderSpec> orders, int pageSize) {
    this.mapper = mapper;
    this.orders = orders;
    this.pageSize = pageSize;
    int n = orders.size();
    this.lookupNames = new String[n];
    this.indexes = new int[n];
    for (int i = 0; i < n; i++) {
      String col = orders.get(i).column();
      this.lookupNames[i] = col.substring(col.lastIndexOf('.') + 1);
    }
  }

  @Override
  public T map(Row row) {
    if (!bound) {
      for (int i = 0; i < lookupNames.length; i++) {
        int idx = row.columnIndex(lookupNames[i]);
        if (idx < 0) {
          throw new IllegalStateException(
              "cursorPaginate needs order column '" + lookupNames[i] + "' in the selected columns");
        }
        indexes[i] = idx;
      }
      mapper = mapper.bind(row);
      bound = true;
    }
    if (count < pageSize) {
      Map<String, @Nullable Object> params = capture(row);
      if (count == 0) {
        firstParams = params;
      }
      lastParams = params;
    }
    count++;
    return mapper.map(row);
  }

  private Map<String, @Nullable Object> capture(Row row) {
    Map<String, @Nullable Object> map = new LinkedHashMap<>(orders.size() * 2);
    for (int i = 0; i < orders.size(); i++) {
      map.put(orders.get(i).column(), row.get(indexes[i], Object.class));
    }
    return map;
  }

  @Nullable Map<String, @Nullable Object> firstParams() {
    return firstParams;
  }

  @Nullable Map<String, @Nullable Object> lastParams() {
    return lastParams;
  }
}
