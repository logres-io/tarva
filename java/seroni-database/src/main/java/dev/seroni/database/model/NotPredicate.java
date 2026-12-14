package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Logical negation of a predicate.
@ValueBased
public record NotPredicate<M>(Predicate<M> inner) implements Predicate<M> {}
