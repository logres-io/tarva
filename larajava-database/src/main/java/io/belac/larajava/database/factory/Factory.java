package io.belac.larajava.database.factory;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.ModelMeta;
import io.belac.larajava.database.model.Models;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// Base class for model test and seeding factories (matching Laravel's model factories without
/// reflection).
///
/// Subclass `Factory<T>`, implement [#modelType()] and [#definition(FakeData)], and customize
/// instances fluently with [#count], [#state], [#sequence], [#forModel], [#forFactory], [#has],
/// [#afterMaking], and [#afterCreating]. Every configuration method returns a new immutable
/// factory view so base factories stay reusable across tests.
public abstract class Factory<T> {

  private final int count;
  private final @Nullable Long seed;
  private final List<FactoryState> states;
  private final List<FactoryRelation> parentFactories;
  private final List<FactoryRelation> childFactories;
  private final List<Consumer<Values>> afterMaking;
  private final List<Consumer<T>> afterCreating;

  protected Factory() {
    this(1, null, List.of(), List.of(), List.of(), List.of(), List.of());
  }

  Factory(
      int count,
      @Nullable Long seed,
      List<FactoryState> states,
      List<FactoryRelation> parentFactories,
      List<FactoryRelation> childFactories,
      List<Consumer<Values>> afterMaking,
      List<Consumer<T>> afterCreating) {
    if (count < 0) {
      throw new IllegalArgumentException("factory count must not be negative, not " + count);
    }
    this.count = count;
    this.seed = seed;
    this.states = List.copyOf(states);
    this.parentFactories = List.copyOf(parentFactories);
    this.childFactories = List.copyOf(childFactories);
    this.afterMaking = List.copyOf(afterMaking);
    this.afterCreating = List.copyOf(afterCreating);
  }

  /// The `@Model` record class this factory produces.
  protected abstract Class<T> modelType();

  /// Default column values for one model instance.
  protected abstract Values definition(FakeData fake);

  /// Returns a factory configured to produce `n` models.
  public Factory<T> count(int n) {
    return copy(n, seed, states, parentFactories, childFactories, afterMaking, afterCreating);
  }

  /// Fixes the PRNG seed for deterministic fake data.
  public Factory<T> seed(long newSeed) {
    return copy(count, newSeed, states, parentFactories, childFactories, afterMaking, afterCreating);
  }

  /// Applies fixed column overrides on top of [#definition(FakeData)].
  public Factory<T> state(Values overrides) {
    return state((values, ignored) -> values.with(overrides));
  }

  /// Applies a transform to each generated row's [Values].
  public Factory<T> state(UnaryOperator<Values> transform) {
    return state((values, ignored) -> transform.apply(values));
  }

  /// Applies an index-aware transform (0-based) to each generated row's [Values].
  public Factory<T> state(BiFunction<Values, Integer, Values> transform) {
    List<FactoryState> next = new ArrayList<>(states.size() + 1);
    next.addAll(states);
    next.add(transform::apply);
    return copy(count, seed, next, parentFactories, childFactories, afterMaking, afterCreating);
  }

  /// Cycles through `sequenceStates` across the generated instances.
  public Factory<T> sequence(Values... sequenceStates) {
    if (sequenceStates.length == 0) {
      return this;
    }
    List<Values> cycle = List.of(sequenceStates);
    return state((values, index) -> values.with(cycle.get(index % cycle.size())));
  }

  /// Binds `foreignKey` to the primary key of an existing saved `parent` model.
  public Factory<T> forModel(Object parent, String foreignKey) {
    @SuppressWarnings("unchecked")
    ModelMeta<Object> meta = (ModelMeta<Object>) ModelMeta.of(parent.getClass());
    Object key = meta.key(parent);
    if (key == null || (key instanceof Long l && l == 0L)) {
      throw new IllegalArgumentException("forModel requires a saved parent model");
    }
    return state(Values.of(foreignKey, key));
  }

  /// Creates a parent via `parentFactory` on demand and sets `foreignKey` to its key.
  public Factory<T> forFactory(Factory<?> parentFactory, String foreignKey) {
    List<FactoryRelation> next = new ArrayList<>(parentFactories.size() + 1);
    next.addAll(parentFactories);
    next.add(new FactoryRelation(parentFactory, foreignKey));
    return copy(count, seed, states, next, childFactories, afterMaking, afterCreating);
  }

  /// After creating each model, runs `childFactory` with `foreignKey` bound to this model's key.
  public Factory<T> has(Factory<?> childFactory, String foreignKey) {
    List<FactoryRelation> next = new ArrayList<>(childFactories.size() + 1);
    next.addAll(childFactories);
    next.add(new FactoryRelation(childFactory, foreignKey));
    return copy(count, seed, states, parentFactories, next, afterMaking, afterCreating);
  }

  /// Runs `callback` after each row's [Values] are built (both `makeValues` and `create`).
  public Factory<T> afterMaking(Consumer<Values> callback) {
    List<Consumer<Values>> next = new ArrayList<>(afterMaking.size() + 1);
    next.addAll(afterMaking);
    next.add(callback);
    return copy(count, seed, states, parentFactories, childFactories, next, afterCreating);
  }

  /// Runs `callback` after each model is persisted via `create` / `createMany`.
  public Factory<T> afterCreating(Consumer<T> callback) {
    List<Consumer<T>> next = new ArrayList<>(afterCreating.size() + 1);
    next.addAll(afterCreating);
    next.add(callback);
    return copy(count, seed, states, parentFactories, childFactories, afterMaking, next);
  }

  /// Builds one set of attribute [Values] without writing to the database.
  public Values makeValues() {
    return makeValues(Values.of());
  }

  /// Builds one set of attribute [Values] with `overrides`, without writing to the database.
  public Values makeValues(Values overrides) {
    FakeData fake = newFakeData();
    return buildValues(fake, 0, overrides, false);
  }

  /// Builds [#count] sets of attribute [Values] without writing to the database.
  public List<Values> makeValuesMany() {
    return makeValuesMany(count);
  }

  /// Builds `n` sets of attribute [Values] without writing to the database.
  public List<Values> makeValuesMany(int n) {
    FakeData fake = newFakeData();
    List<Values> out = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      out.add(buildValues(fake, i, Values.of(), false));
    }
    return out;
  }

  /// Creates and persists one model instance (plus any configured `forFactory` / `has` relations).
  public T create() {
    return create(Values.of());
  }

  /// Creates and persists one model instance with `overrides`.
  public T create(Values overrides) {
    FakeData fake = newFakeData();
    return createOne(fake, 0, overrides);
  }

  /// Creates and persists [#count] model instances.
  public List<T> createMany() {
    return createMany(count);
  }

  /// Creates and persists `n` model instances.
  public List<T> createMany(int n) {
    FakeData fake = newFakeData();
    List<T> out = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      out.add(createOne(fake, i, Values.of()));
    }
    return out;
  }

  private T createOne(FakeData fake, int index, Values overrides) {
    Values row = buildValues(fake, index, overrides, true);
    T created = Models.create(modelType(), row);
    for (Consumer<T> callback : afterCreating) {
      callback.accept(created);
    }
    if (!childFactories.isEmpty()) {
      for (FactoryRelation child : childFactories) {
        child.factory().forModel(created, child.foreignKey()).createMany();
      }
    }
    return created;
  }

  private Values buildValues(FakeData fake, int index, Values overrides, boolean persistParents) {
    Values current = definition(fake);
    if (persistParents && !parentFactories.isEmpty()) {
      for (FactoryRelation parentRel : parentFactories) {
        Object parent = parentRel.factory().create();
        @SuppressWarnings("unchecked")
        ModelMeta<Object> parentMeta = (ModelMeta<Object>) ModelMeta.of(parent.getClass());
        current = current.with(parentRel.foreignKey(), parentMeta.key(parent));
      }
    }
    for (FactoryState s : states) {
      current = s.apply(current, index);
    }
    if (!overrides.isEmpty()) {
      current = current.with(overrides);
    }
    for (Consumer<Values> callback : afterMaking) {
      callback.accept(current);
    }
    return current;
  }

  private FakeData newFakeData() {
    Random random = seed != null ? new Random(seed) : new Random();
    return new FakeData(random, DB.connection().clock());
  }

  private Factory<T> copy(
      int newCount,
      @Nullable Long newSeed,
      List<FactoryState> newStates,
      List<FactoryRelation> newParents,
      List<FactoryRelation> newChildren,
      List<Consumer<Values>> newAfterMaking,
      List<Consumer<T>> newAfterCreating) {
    return new ConfiguredFactory<>(
        this,
        newCount,
        newSeed,
        newStates,
        newParents,
        newChildren,
        newAfterMaking,
        newAfterCreating);
  }
}
