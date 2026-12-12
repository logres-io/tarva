package io.belac.larajava.database;

import org.jspecify.annotations.Nullable;

/// A row copied out of a result. The column names are shared by every row of one query.
final class DetachedRow extends Row {

  private final String[] names;
  private final @Nullable Object[] values;

  DetachedRow(String[] names, @Nullable Object[] values) {
    this.names = names;
    this.values = values;
  }

  @Override
  public int columnCount() {
    return names.length;
  }

  @Override
  public String columnName(int index) {
    return names[index];
  }

  @Override
  public Row detach() {
    return this;
  }

  @Override
  protected @Nullable Object raw(int index) {
    return values[index];
  }
}
