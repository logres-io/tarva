package io.belac.larajava.database.model;

import io.belac.larajava.database.Values;
import org.jspecify.annotations.Nullable;

/// Lifecycle observer for a `@Model` record `T`. Register via [Models#observe(Class, ModelObserver)]
/// or [ModelHooks#observe(Class, ModelObserver)].
///
/// Because Larajava models are immutable records, before-write hooks ([#creating], [#updating],
/// [#saving]) return the (possibly transformed) [Values] to write, while after-write hooks receive
/// the persisted record(s). Throwing an exception from any before-hook aborts the write.
public interface ModelObserver<T> {

  /// Runs before a new row is inserted. Return `values` (or a transformed copy) to persist.
  default Values creating(Values values) {
    return values;
  }

  /// Runs after a new row has been inserted.
  default void created(T model) {}

  /// Runs before an existing row is updated via `Models.update` or `Models.save`.
  default Values updating(T existing, Values changes) {
    return changes;
  }

  /// Runs after an existing row has been updated.
  default void updated(T previous, T current) {}

  /// Runs before every create, update, or save (`previous` is `null` during create).
  default Values saving(@Nullable T previous, Values values) {
    return values;
  }

  /// Runs after every create, update, or save.
  default void saved(T model) {}

  /// Runs before a model is deleted (soft-deleted for `@SoftDeletes`, otherwise hard-deleted).
  default void deleting(T model) {}

  /// Runs after a model has been deleted.
  default void deleted(T model) {}

  /// Runs before a model is permanently removed via `Models.forceDelete`.
  default void forceDeleting(T model) {}

  /// Runs after a model has been permanently removed via `Models.forceDelete`.
  default void forceDeleted(T model) {}

  /// Runs before a soft-deleted model is restored via `Models.restore`.
  default void restoring(T model) {}

  /// Runs after a soft-deleted model has been restored via `Models.restore`.
  default void restored(T model) {}
}
