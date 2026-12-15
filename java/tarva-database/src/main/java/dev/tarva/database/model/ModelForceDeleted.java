package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Dispatched after a model is permanently removed via `Models.forceDelete`.
@ValueBased
public record ModelForceDeleted<T>(T model) implements ModelEvent<T> {}
