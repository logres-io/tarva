package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Dispatched after a model is created.
@ValueBased
public record ModelCreated<T>(T model) implements ModelEvent<T> {}
