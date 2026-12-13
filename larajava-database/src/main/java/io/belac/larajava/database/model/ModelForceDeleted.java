package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Dispatched after a model is permanently removed via `Models.forceDelete`.
@ValueBased
public record ModelForceDeleted<T>(T model) implements ModelEvent<T> {}
