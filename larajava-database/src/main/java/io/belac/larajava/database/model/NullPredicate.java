package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// `column is null` or `column is not null` predicate.
@ValueBased
public record NullPredicate<M>(String column, boolean negated) implements Predicate<M> {}
