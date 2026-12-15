package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// `column between low and high` predicate.
@ValueBased
public record BetweenPredicate<M>(String column, Object low, Object high)
    implements Predicate<M> {}
