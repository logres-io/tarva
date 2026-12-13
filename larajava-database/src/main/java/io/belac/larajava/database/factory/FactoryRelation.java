package io.belac.larajava.database.factory;

import io.belac.larajava.ValueBased;

/// Parent or child factory link bound via `forFactory` or `has`.
@ValueBased
record FactoryRelation(Factory<?> factory, String foreignKey) {}
