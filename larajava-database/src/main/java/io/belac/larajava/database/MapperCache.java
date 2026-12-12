package io.belac.larajava.database;

/// The mapper for each class `select(type, …)` is called with, resolved once and kept as long
/// as the class is loaded.
final class MapperCache extends ClassValue<RowMapper<?>> {

  static final MapperCache INSTANCE = new MapperCache();

  private MapperCache() {}

  @SuppressWarnings("unchecked")
  static <T> RowMapper<T> of(Class<T> type) {
    return (RowMapper<T>) INSTANCE.get(type);
  }

  @Override
  protected RowMapper<?> computeValue(Class<?> type) {
    if (type == Row.class) {
      return Row::detach;
    }
    ValueKind kind = ValueKind.of(type);
    if (kind != ValueKind.UNSUPPORTED) {
      return new ScalarMapper<>(type, kind);
    }
    if (type.isRecord()) {
      return RecordMapper.of(type);
    }
    throw new IllegalArgumentException(
        "cannot map rows to " + type.getName()
            + ": use a record, Row, a scalar type such as String or Long, or pass a RowMapper");
  }
}
