package io.belac.larajava.database;

import io.belac.larajava.database.model.ModelMeta;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Maps rows into a list, or just the first row. A record mapper is bound to the result's
/// columns at the first row. A model's mapper is first told the model's columns when the
/// statement selects them first ([JdbcRow#nameModelColumns]), so it binds without reading
/// labels from the driver.
final class MappingSink<T extends @Nullable Object> implements RowSink {

  private RowMapper<T> mapper;
  private final boolean firstOnly;
  private final List<T> rows;
  private T first;
  private boolean found;

  @SuppressWarnings("NullAway.Init") // `first` is set before `found` turns true
  MappingSink(RowMapper<T> mapper, boolean firstOnly) {
    this.mapper = mapper;
    this.firstOnly = firstOnly;
    this.rows = firstOnly ? List.of() : new ArrayList<>();
  }

  @Override
  public boolean accept(Row row) {
    if (!found) {
      found = true;
      if (mapper instanceof ModelMeta<?> meta && row instanceof JdbcRow jdbc) {
        jdbc.nameModelColumns(meta);
      }
      mapper = mapper.bind(row);
      if (firstOnly) {
        first = mapper.map(row);
        return false;
      }
    }
    rows.add(mapper.map(row));
    return true;
  }

  List<T> rows() {
    return rows;
  }

  boolean found() {
    return found;
  }

  /// The first row's value; only meaningful when [#found()].
  T first() {
    return first;
  }
}
