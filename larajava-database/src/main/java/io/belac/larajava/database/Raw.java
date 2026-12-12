package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A fragment of SQL used as written, with its own `?` arguments, made by
/// `DB.raw("votes + ?", 1)`. Never build the SQL from user input; bind values instead.
@ValueBased
public record Raw(String sql, List<@Nullable Object> args) {

  public Raw {
    args = Collections.unmodifiableList(new ArrayList<>(args));
  }

  public static Raw of(String sql, @Nullable Object... args) {
    return new Raw(sql, Arrays.asList(args));
  }

  @Override
  public String toString() {
    return "Raw[" + sql + "]";
  }
}
