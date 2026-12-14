package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Dispatched after a model is updated (`previous` is the state before the write, `model` after).
@ValueBased
public record ModelUpdated<T>(T previous, T model) implements ModelEvent<T> {}
