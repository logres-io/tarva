package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Dispatched after a soft-deleted model is restored via `Models.restore`.
@ValueBased
public record ModelRestored<T>(T model) implements ModelEvent<T> {}
