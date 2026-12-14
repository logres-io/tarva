package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Dispatched after a model is deleted (soft-deleted for `@SoftDeletes`, otherwise hard-deleted).
@ValueBased
public record ModelDeleted<T>(T model) implements ModelEvent<T> {}
