package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Logical negation of a predicate.
@ValueBased
public record NotPredicate<M>(Predicate<M> inner) implements Predicate<M> {}
