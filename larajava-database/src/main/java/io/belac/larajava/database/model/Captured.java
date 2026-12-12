package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// What [ModelQueryLog#capture] returns: the body's result and the statements the model layer
/// ran, in order.
///
/// @param result what the body returned
/// @param statements one entry per statement, without bound values
@ValueBased
public record Captured<T extends @Nullable Object>(T result, List<String> statements) {

  /// Copies the lists, which are then unmodifiable.
  public Captured {
    statements = List.copyOf(statements);
  }
}
