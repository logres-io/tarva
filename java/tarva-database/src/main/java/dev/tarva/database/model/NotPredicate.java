package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Logical negation of a predicate.
@ValueBased
public record NotPredicate<M>(Predicate<M> inner) implements Predicate<M> {}
