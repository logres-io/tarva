package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Relative timestamp predicate (`isPast`, `isFuture`, `isToday`, etc.).
@ValueBased
public record TemporalPredicate<M>(String column, TemporalKind kind) implements Predicate<M> {}
