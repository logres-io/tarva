package io.belac.larajava.event;

/// Handles a dispatched domain event of type `E` (a concrete event type, super-interface, or
/// `Object` for wildcard listeners).
@FunctionalInterface
public interface EventListener<E> {

  void handle(E event) throws Exception;
}
