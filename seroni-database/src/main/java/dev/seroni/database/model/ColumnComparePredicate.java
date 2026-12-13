package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// `left_column op right_column` predicate.
@ValueBased
public record ColumnComparePredicate<M>(String leftColumn, String operator, String rightColumn)
    implements Predicate<M> {}
