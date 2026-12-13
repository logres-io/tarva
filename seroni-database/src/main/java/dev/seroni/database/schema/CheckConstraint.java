package dev.seroni.database.schema;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// A table-level SQL `CHECK` constraint added via [Blueprint#check].
@ValueBased
public record CheckConstraint(@Nullable String name, String expression) {}
