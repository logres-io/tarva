package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// A record without `@Model`, so it has no generated metadata.
@ValueBased
public record NotAModel(long id) {}
