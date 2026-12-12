package io.belac.larajava.database.model;

import io.belac.larajava.database.Row;
import io.belac.larajava.database.RowMapper;
import java.util.List;

/// Maps the rows of a belongs-to-many query: each row is a related model, and its pivot
/// column (the parent's key) is added to `parentKeys`, so the two lists line up. Bound once
/// per result, like the model's own mapper.
final class PivotMapper<R> implements RowMapper<R> {

  private final RowMapper<R> models;
  private final String keyColumn;
  private final Class<?> keyType;
  private final List<Object> parentKeys;
  private final int keyIndex;

  private PivotMapper(
      RowMapper<R> models, String keyColumn, Class<?> keyType, List<Object> parentKeys,
      int keyIndex) {
    this.models = models;
    this.keyColumn = keyColumn;
    this.keyType = keyType;
    this.parentKeys = parentKeys;
    this.keyIndex = keyIndex;
  }

  /// A mapper reading models with `meta` and the parent key from `keyColumn` as `keyType`.
  PivotMapper(ModelMeta<R> meta, String keyColumn, Class<?> keyType, List<Object> parentKeys) {
    this(meta, keyColumn, keyType, parentKeys, -1);
  }

  @Override
  public RowMapper<R> bind(Row first) {
    return new PivotMapper<>(models.bind(first), keyColumn, keyType, parentKeys,
        Components.index(first, keyColumn, PivotMapper.class));
  }

  @Override
  public R map(Row row) {
    if (keyIndex < 0) {
      return bind(row).map(row);
    }
    R model = models.map(row);
    Object key = Keys.normalize(row.get(keyIndex, keyType));
    if (key == null) {
      throw new IllegalStateException("pivot column '" + keyColumn + "' is NULL");
    }
    parentKeys.add(key);
    return model;
  }
}
