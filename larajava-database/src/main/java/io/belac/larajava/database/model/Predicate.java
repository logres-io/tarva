package io.belac.larajava.database.model;

/// A compile-time type-checked filter predicate for model `M`, built from generated typed columns
/// on `<Model>_` (for example `Post_.title.startsWith("Hello").and(Post_.votes.ge(10L))`).
public sealed interface Predicate<M>
    permits ComparePredicate,
        ColumnComparePredicate,
        InPredicate,
        BetweenPredicate,
        NullPredicate,
        LikePredicate,
        TemporalPredicate,
        AndPredicate,
        OrPredicate,
        NotPredicate {

  /// Combines this predicate with `other` using SQL `and`.
  default Predicate<M> and(Predicate<M> other) {
    return new AndPredicate<>(this, other);
  }

  /// Combines this predicate with `other` using SQL `or`.
  default Predicate<M> or(Predicate<M> other) {
    return new OrPredicate<>(this, other);
  }

  /// Negates this predicate.
  default Predicate<M> not() {
    return new NotPredicate<>(this);
  }
}
