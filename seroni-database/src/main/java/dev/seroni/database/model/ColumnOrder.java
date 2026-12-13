package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// A typed ordering clause on model `M` (`Post_.votes.desc()`).
@ValueBased
public record ColumnOrder<M>(String column, boolean ascending) {}
