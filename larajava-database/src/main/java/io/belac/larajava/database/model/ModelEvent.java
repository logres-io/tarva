package io.belac.larajava.database.model;

/// Lifecycle event dispatched through [io.belac.larajava.event.EventDispatcher] when models are
/// created, updated, deleted, force-deleted, or restored.
public sealed interface ModelEvent<T>
    permits ModelCreated, ModelUpdated, ModelDeleted, ModelForceDeleted, ModelRestored {

  /// The model record affected by this lifecycle event.
  T model();
}
