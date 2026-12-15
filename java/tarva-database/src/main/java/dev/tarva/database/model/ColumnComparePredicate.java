package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// `left_column op right_column` predicate.
@ValueBased
public record ColumnComparePredicate<M>(String leftColumn, String operator, String rightColumn)
    implements Predicate<M> {}
