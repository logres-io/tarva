package io.belac.larajava.event;

import io.belac.larajava.ValueBased;

/// Immutable registration pairing an event type (class or interface) with its [EventListener].
@ValueBased
public record ListenerRegistration<E>(
    Class<E> eventType, EventListener<E> listener, boolean atDispatch) {

  boolean matches(Object event) {
    return eventType.isInstance(event);
  }

  void invoke(Object event) throws Exception {
    listener.handle(eventType.cast(event));
  }
}
