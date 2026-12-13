package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// `column is null` or `column is not null` predicate.
@ValueBased
public record NullPredicate<M>(String column, boolean negated) implements Predicate<M> {}
