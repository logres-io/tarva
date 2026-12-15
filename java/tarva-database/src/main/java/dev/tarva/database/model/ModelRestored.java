package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Dispatched after a soft-deleted model is restored via `Models.restore`.
@ValueBased
public record ModelRestored<T>(T model) implements ModelEvent<T> {}
