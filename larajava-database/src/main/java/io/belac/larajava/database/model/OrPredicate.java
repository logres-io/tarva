package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Disjunction of two predicates (`left or right`).
@ValueBased
public record OrPredicate<M>(Predicate<M> left, Predicate<M> right) implements Predicate<M> {}
