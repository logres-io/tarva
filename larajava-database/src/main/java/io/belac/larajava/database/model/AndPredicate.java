package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Conjunction of two predicates (`left and right`).
@ValueBased
public record AndPredicate<M>(Predicate<M> left, Predicate<M> right) implements Predicate<M> {}
