package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Relative timestamp predicate (`isPast`, `isFuture`, `isToday`, etc.).
@ValueBased
public record TemporalPredicate<M>(String column, TemporalKind kind) implements Predicate<M> {}
