package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// `column like pattern` / `not like` predicate.
@ValueBased
public record LikePredicate<M>(
    String column, String pattern, boolean caseSensitive, boolean negated)
    implements Predicate<M> {}
