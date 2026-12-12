package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// `column between low and high` predicate.
@ValueBased
public record BetweenPredicate<M>(String column, Object low, Object high)
    implements Predicate<M> {}
