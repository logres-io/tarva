package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// A record without `@Model`, so it has no generated metadata.
@ValueBased
public record NotAModel(long id) {}
