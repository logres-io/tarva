package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Dispatched after a model is deleted (soft-deleted for `@SoftDeletes`, otherwise hard-deleted).
@ValueBased
public record ModelDeleted<T>(T model) implements ModelEvent<T> {}
