package dev.seroni.database.factory;

import dev.seroni.database.Values;

/// Transforms a factory's generated [Values] for the `index`-th item (0-based).
@FunctionalInterface
interface FactoryState {

  Values apply(Values current, int index);
}
