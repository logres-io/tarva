package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// A record without `@Model`, so it has no generated metadata.
@ValueBased
public record NotAModel(long id) {}
