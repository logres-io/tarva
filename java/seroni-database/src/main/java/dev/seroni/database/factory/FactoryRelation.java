package dev.seroni.database.factory;

import dev.seroni.ValueBased;

/// Parent or child factory link bound via `forFactory` or `has`.
@ValueBased
record FactoryRelation(Factory<?> factory, String foreignKey) {}
