package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// `column op value` predicate.
@ValueBased
public record ComparePredicate<M>(String column, String operator, Object value)
    implements Predicate<M> {}
