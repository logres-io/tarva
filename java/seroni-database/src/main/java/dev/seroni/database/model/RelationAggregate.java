package dev.seroni.database.model;

import dev.seroni.ValueBased;

/// Metadata for a related aggregate component (`@Sum`, `@Avg`, `@Min`, `@Max`, `@Exists`).
@ValueBased
public record RelationAggregate(
    String component,
    String relation,
    String column,
    AggregateKind kind,
    Class<?> valueType) {}
