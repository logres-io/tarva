package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// `column op value` predicate.
@ValueBased
public record ComparePredicate<M>(String column, String operator, Object value)
    implements Predicate<M> {}
