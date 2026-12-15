package dev.tarva.database.query;

import dev.tarva.ValueBased;

/// One structured `ORDER BY` column and direction recorded on a [Query] for cursor pagination.
@ValueBased
public record OrderSpec(String column, boolean ascending) {}
