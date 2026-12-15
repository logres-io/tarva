package dev.tarva.database.model;

import dev.tarva.ValueBased;

/// A [Count] component: `component` holds the number of rows of the relationship `relation`.
@ValueBased
public record RelationCount(String component, String relation) {}
