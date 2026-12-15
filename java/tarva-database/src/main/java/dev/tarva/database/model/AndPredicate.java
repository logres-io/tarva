package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Conjunction of two predicates (`left and right`).
@ValueBased
public record AndPredicate<M>(Predicate<M> left, Predicate<M> right) implements Predicate<M> {}
