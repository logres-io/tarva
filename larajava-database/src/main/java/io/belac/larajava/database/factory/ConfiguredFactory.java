package io.belac.larajava.database.factory;

import io.belac.larajava.database.Values;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Immutable configured copy of a [Factory] delegating [#modelType()] and [#definition(FakeData)]
/// to the base factory.
final class ConfiguredFactory<T> extends Factory<T> {

  private final Factory<T> delegate;

  ConfiguredFactory(
      Factory<T> delegate,
      int count,
      @Nullable Long seed,
      List<FactoryState> states,
      List<FactoryRelation> parentFactories,
      List<FactoryRelation> childFactories,
      List<Consumer<Values>> afterMaking,
      List<Consumer<T>> afterCreating) {
    super(count, seed, states, parentFactories, childFactories, afterMaking, afterCreating);
    this.delegate = delegate;
  }

  @Override
  protected Class<T> modelType() {
    return delegate.modelType();
  }

  @Override
  protected Values definition(FakeData fake) {
    return delegate.definition(fake);
  }
}
