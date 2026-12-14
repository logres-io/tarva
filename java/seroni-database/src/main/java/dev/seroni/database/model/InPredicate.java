package dev.seroni.database.model;

import dev.seroni.ValueBased;
import java.util.Collection;

/// `column in (...)` or `column not in (...)` predicate.
@ValueBased
public record InPredicate<M>(String column, Collection<?> values, boolean negated)
    implements Predicate<M> {}
