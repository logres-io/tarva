package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// `column is null` or `column is not null` predicate.
@ValueBased
public record NullPredicate<M>(String column, boolean negated) implements Predicate<M> {}
