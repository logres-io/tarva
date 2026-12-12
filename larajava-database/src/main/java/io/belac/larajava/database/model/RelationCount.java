package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;

/// A [Count] component: `component` holds the number of rows of the relationship `relation`.
@ValueBased
public record RelationCount(String component, String relation) {}
