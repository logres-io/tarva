package dev.tarva.database.model;

import dev.tarva.ValueBased;
import java.util.Collection;

/// `column in (...)` or `column not in (...)` predicate.
@ValueBased
public record InPredicate<M>(String column, Collection<?> values, boolean negated)
    implements Predicate<M> {}
