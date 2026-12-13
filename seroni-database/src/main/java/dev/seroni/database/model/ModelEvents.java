package dev.seroni.database.model;

import dev.seroni.event.EventDispatcher;

/// Dispatches [ModelEvent] instances through the active [EventDispatcher] when one is bound.
final class ModelEvents {

  private ModelEvents() {}

  static boolean isDispatcherBound() {
    return EventDispatcher.KEY.isBound();
  }

  static void dispatch(ModelEvent<?> event) {
    if (EventDispatcher.KEY.isBound()) {
      EventDispatcher.KEY.get().dispatch(event);
    }
  }
}
