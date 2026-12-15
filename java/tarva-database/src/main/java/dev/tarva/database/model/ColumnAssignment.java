package dev.tarva.database.model;

import dev.tarva.ValueBased;
import org.jspecify.annotations.Nullable;

/// A compile-time type-checked column assignment created by [TypedColumn#set(Object)] or
/// [TypedColumn#incrementBy(Number)] for use in [ModelQuery#update(ColumnAssignment[])].
@ValueBased
public record ColumnAssignment<M>(String column, @Nullable Object value, boolean increment) {}
