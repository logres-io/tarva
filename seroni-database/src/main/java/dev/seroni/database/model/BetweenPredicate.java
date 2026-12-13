package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// `column between low and high` predicate.
@ValueBased
public record BetweenPredicate<M>(String column, Object low, Object high)
    implements Predicate<M> {}
