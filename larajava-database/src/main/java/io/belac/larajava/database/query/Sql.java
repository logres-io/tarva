package io.belac.larajava.database.query;

import io.belac.larajava.ValueBased;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A statement and the values bound to its `?` placeholders, as [Query#toSql()] returns it.
@ValueBased
public record Sql(String sql, List<@Nullable Object> args) {

  public Sql {
    args = Collections.unmodifiableList(new ArrayList<>(args));
  }

  /// The SQL only: bound values never go to logs.
  @Override
  public String toString() {
    return "Sql[" + sql + "]";
  }
}
