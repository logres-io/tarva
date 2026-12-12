package io.belac.larajava.database;

import org.jspecify.annotations.Nullable;

/// A [RecordMapper] with the column positions of one result. Used by one query on one thread.
final class BoundRecordMapper<T> implements RowMapper<T> {

  private final RecordMapper<T> mapper;
  private final int[] index;
  private final @Nullable Object[] args;

  BoundRecordMapper(RecordMapper<T> mapper, int[] index) {
    this.mapper = mapper;
    this.index = index;
    this.args = new Object[index.length];
  }

  @Override
  public T map(Row row) {
    return mapper.construct(row, index, args);
  }
}
