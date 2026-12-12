package io.belac.larajava.event;

import io.belac.larajava.foundation.BootContext;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/// Fluent builder for registering event listeners on an [EventDispatcher].
public final class EventDispatcherBuilder {

  private final List<ListenerRegistration<?>> registrations = new ArrayList<>();

  EventDispatcherBuilder() {}

  /// Registers a listener for `eventType` (concrete class, interface, or `Object.class`). Inside a
  /// database transaction this listener waits until the outermost transaction commits.
  public <E> EventDispatcherBuilder listen(Class<E> eventType, EventListener<E> listener) {
    registrations.add(new ListenerRegistration<>(eventType, listener, false));
    return this;
  }

  /// Registers a listener that always runs immediately at dispatch time, even inside an open
  /// database transaction.
  public <E> EventDispatcherBuilder listenAtDispatch(
      Class<E> eventType, EventListener<E> listener) {
    registrations.add(new ListenerRegistration<>(eventType, listener, true));
    return this;
  }

  /// Builds an [EventDispatcher] directly.
  public EventDispatcher build() {
    return new EventDispatcher(List.copyOf(registrations));
  }

  /// Returns a service factory for `Application.configure(...).withServices(EventDispatcher.KEY, ...)`.
  public Function<BootContext, EventDispatcher> boot() {
    List<ListenerRegistration<?>> snapshot = List.copyOf(registrations);
    return ctx -> new EventDispatcher(snapshot);
  }
}
