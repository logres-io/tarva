package io.belac.larajava.database.model;

import java.time.Instant;

/// A typed `Instant` column descriptor adding relative clock predicates (`isPast`, `isFuture`,
/// `isToday`, `isBeforeToday`, `isAfterToday`), evaluated in UTC against the application's clock.
public final class TemporalColumn<M> extends TypedColumn<M, Instant> {

  public TemporalColumn(String name) {
    super(name, Instant.class);
  }

  public Predicate<M> isPast() {
    return new TemporalPredicate<>(name(), TemporalKind.PAST);
  }

  public Predicate<M> isFuture() {
    return new TemporalPredicate<>(name(), TemporalKind.FUTURE);
  }

  public Predicate<M> isToday() {
    return new TemporalPredicate<>(name(), TemporalKind.TODAY);
  }

  public Predicate<M> isBeforeToday() {
    return new TemporalPredicate<>(name(), TemporalKind.BEFORE_TODAY);
  }

  public Predicate<M> isAfterToday() {
    return new TemporalPredicate<>(name(), TemporalKind.AFTER_TODAY);
  }
}
