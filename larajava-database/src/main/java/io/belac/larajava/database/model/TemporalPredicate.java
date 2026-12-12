package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Relative timestamp predicate (`isPast`, `isFuture`, `isToday`, etc.).
@ValueBased
public record TemporalPredicate<M>(String column, TemporalKind kind) implements Predicate<M> {}
