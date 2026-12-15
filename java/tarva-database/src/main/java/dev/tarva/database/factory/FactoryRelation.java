package dev.tarva.database.factory;

import dev.tarva.ValueBased;

/// Parent or child factory link bound via `forFactory` or `has`.
@ValueBased
record FactoryRelation(Factory<?> factory, String foreignKey) {}
