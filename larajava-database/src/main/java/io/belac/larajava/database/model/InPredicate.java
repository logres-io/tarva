package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.util.Collection;

/// `column in (...)` or `column not in (...)` predicate.
@ValueBased
public record InPredicate<M>(String column, Collection<?> values, boolean negated)
    implements Predicate<M> {}
