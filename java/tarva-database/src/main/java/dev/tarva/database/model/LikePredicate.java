package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// `column like pattern` / `not like` predicate.
@ValueBased
public record LikePredicate<M>(
    String column, String pattern, boolean caseSensitive, boolean negated)
    implements Predicate<M> {}
