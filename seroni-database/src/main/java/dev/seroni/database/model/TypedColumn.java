package dev.seroni.database.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A compile-time typed column descriptor generated on `<Model>_` (for example `Post_.userId`,
/// `Post_.votes`), enabling type-checked predicates and ordering like Laravel Rust.
public class TypedColumn<M, T> {

  private final String name;
  private final Class<T> type;

  public TypedColumn(String name, Class<T> type) {
    this.name = name;
    this.type = type;
  }

  public String name() {
    return name;
  }

  public Class<T> type() {
    return type;
  }

  public Predicate<M> eq(T value) {
    return new ComparePredicate<>(name, "=", value);
  }

  public Predicate<M> ne(T value) {
    return new ComparePredicate<>(name, "!=", value);
  }

  public Predicate<M> lt(T value) {
    return new ComparePredicate<>(name, "<", value);
  }

  public Predicate<M> le(T value) {
    return new ComparePredicate<>(name, "<=", value);
  }

  public Predicate<M> gt(T value) {
    return new ComparePredicate<>(name, ">", value);
  }

  public Predicate<M> ge(T value) {
    return new ComparePredicate<>(name, ">=", value);
  }

  public Predicate<M> eq(TypedColumn<M, T> other) {
    return new ColumnComparePredicate<>(name, "=", other.name);
  }

  public Predicate<M> ne(TypedColumn<M, T> other) {
    return new ColumnComparePredicate<>(name, "!=", other.name);
  }

  public Predicate<M> lt(TypedColumn<M, T> other) {
    return new ColumnComparePredicate<>(name, "<", other.name);
  }

  public Predicate<M> le(TypedColumn<M, T> other) {
    return new ColumnComparePredicate<>(name, "<=", other.name);
  }

  public Predicate<M> gt(TypedColumn<M, T> other) {
    return new ColumnComparePredicate<>(name, ">", other.name);
  }

  public Predicate<M> ge(TypedColumn<M, T> other) {
    return new ColumnComparePredicate<>(name, ">=", other.name);
  }

  public Predicate<M> in(Collection<T> values) {
    return new InPredicate<>(name, values, false);
  }

  @SafeVarargs
  public final Predicate<M> in(T... values) {
    List<T> list = new ArrayList<>(values.length);
    for (T v : values) {
      list.add(v);
    }
    return new InPredicate<>(name, Collections.unmodifiableList(list), false);
  }

  public Predicate<M> notIn(Collection<T> values) {
    return new InPredicate<>(name, values, true);
  }

  @SafeVarargs
  public final Predicate<M> notIn(T... values) {
    List<T> list = new ArrayList<>(values.length);
    for (T v : values) {
      list.add(v);
    }
    return new InPredicate<>(name, Collections.unmodifiableList(list), true);
  }

  public Predicate<M> between(T low, T high) {
    return new BetweenPredicate<>(name, low, high);
  }

  public Predicate<M> isNull() {
    return new NullPredicate<>(name, false);
  }

  public Predicate<M> isNotNull() {
    return new NullPredicate<>(name, true);
  }

  public ColumnOrder<M> asc() {
    return new ColumnOrder<>(name, true);
  }

  public ColumnOrder<M> desc() {
    return new ColumnOrder<>(name, false);
  }

  /// Creates a type-checked column assignment for `ModelQuery.update(...)`.
  public ColumnAssignment<M> set(@Nullable T value) {
    return new ColumnAssignment<>(name, value, false);
  }

  /// Creates an atomic relative increment assignment (`col = col + delta`) for `ModelQuery.update(...)`.
  public ColumnAssignment<M> incrementBy(Number delta) {
    return new ColumnAssignment<>(name, delta, true);
  }
}
