package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// `column op value` predicate.
@ValueBased
public record ComparePredicate<M>(String column, String operator, Object value)
    implements Predicate<M> {}
