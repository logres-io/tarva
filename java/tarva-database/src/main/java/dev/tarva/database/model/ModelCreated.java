package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// Dispatched after a model is created.
@ValueBased
public record ModelCreated<T>(T model) implements ModelEvent<T> {}
