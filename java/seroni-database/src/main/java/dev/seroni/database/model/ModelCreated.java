package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Dispatched after a model is created.
@ValueBased
public record ModelCreated<T>(T model) implements ModelEvent<T> {}
