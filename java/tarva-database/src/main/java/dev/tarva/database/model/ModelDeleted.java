package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Dispatched after a model is deleted (soft-deleted for `@SoftDeletes`, otherwise hard-deleted).
@ValueBased
public record ModelDeleted<T>(T model) implements ModelEvent<T> {}
