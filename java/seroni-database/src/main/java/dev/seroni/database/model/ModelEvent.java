package dev.seroni.database.model;

/// Lifecycle event dispatched through [dev.seroni.event.EventDispatcher] when models are
/// created, updated, deleted, force-deleted, or restored.
public sealed interface ModelEvent<T>
    permits ModelCreated, ModelUpdated, ModelDeleted, ModelForceDeleted, ModelRestored {

  /// The model record affected by this lifecycle event.
  T model();
}
