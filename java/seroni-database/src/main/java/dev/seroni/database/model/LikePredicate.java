package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// `column like pattern` / `not like` predicate.
@ValueBased
public record LikePredicate<M>(
    String column, String pattern, boolean caseSensitive, boolean negated)
    implements Predicate<M> {}
