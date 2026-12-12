package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// A typed ordering clause on model `M` (`Post_.votes.desc()`).
@ValueBased
public record ColumnOrder<M>(String column, boolean ascending) {}
