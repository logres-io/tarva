package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Dispatched after a soft-deleted model is restored via `Models.restore`.
@ValueBased
public record ModelRestored<T>(T model) implements ModelEvent<T> {}
