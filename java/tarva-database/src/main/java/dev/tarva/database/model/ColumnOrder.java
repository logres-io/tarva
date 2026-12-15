package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// A typed ordering clause on model `M` (`Post_.votes.desc()`).
@ValueBased
public record ColumnOrder<M>(String column, boolean ascending) {}
