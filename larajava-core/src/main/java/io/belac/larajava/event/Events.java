package io.belac.larajava.event;

/// Static entry point to the application's [EventDispatcher], matching Laravel's `Event::dispatch`
/// and Go's `event.Dispatch`.
public final class Events {

  private Events() {}

  public static EventDispatcher dispatcher() {
    return EventDispatcher.KEY.get();
  }

  /// Dispatches `event` synchronously (or defers regular listeners until the active database
  /// transaction commits).
  public static void dispatch(Object event) {
    dispatcher().dispatch(event);
  }

  /// Dispatches `event` asynchronously on a background virtual thread (after commit if inside a
  /// database transaction).
  public static void dispatchInBackground(Object event) {
    dispatcher().dispatchInBackground(event);
  }
}
