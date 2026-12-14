package dev.seroni.database.model;

import dev.seroni.ValueBased;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Pairs a related model loaded from a `@BelongsToMany` relationship with extra columns read from
/// the pivot table.
@ValueBased
public record WithPivot<T>(T model, Map<String, @Nullable Object> pivot) {

  public WithPivot {
    pivot = Collections.unmodifiableMap(new LinkedHashMap<>(pivot));
  }

  public @Nullable Object pivotValue(String column) {
    return pivot.get(column);
  }
}
