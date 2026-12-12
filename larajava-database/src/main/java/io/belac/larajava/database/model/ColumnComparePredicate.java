package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// `left_column op right_column` predicate.
@ValueBased
public record ColumnComparePredicate<M>(String leftColumn, String operator, String rightColumn)
    implements Predicate<M> {}
