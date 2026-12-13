package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// Dispatched after a model is updated (`previous` is the state before the write, `model` after).
@ValueBased
public record ModelUpdated<T>(T previous, T model) implements ModelEvent<T> {}
