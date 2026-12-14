package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Dispatched after a model is permanently removed via `Models.forceDelete`.
@ValueBased
public record ModelForceDeleted<T>(T model) implements ModelEvent<T> {}
