package io.belac.larajava.event;

import io.belac.larajava.foundation.Application;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/// Per-application event fake for tests, matching Laravel's `Event::fake`, Go's `eventtest.Fake`,
/// and Rust's `laravel::events::fake`. Closes cleanly to restore real listeners.
public final class EventFake implements AutoCloseable {

  private final EventDispatcher dispatcher;
  private final Set<Class<?>> onlyTypes;
  private final Set<Class<?>> exceptTypes;
  private final CopyOnWriteArrayList<Object> recorded = new CopyOnWriteArrayList<>();

  private EventFake(
      EventDispatcher dispatcher, Set<Class<?>> onlyTypes, Set<Class<?>> exceptTypes) {
    this.dispatcher = dispatcher;
    this.onlyTypes = onlyTypes;
    this.exceptTypes = exceptTypes;
    dispatcher.installFake(this);
  }

  /// Fakes every event dispatched through `app`.
  public static EventFake on(Application app) {
    return new EventFake(resolve(app), Set.of(), Set.of());
  }

  /// Fakes only events assignable to any of `types`; all other events run their real listeners.
  public static EventFake only(Application app, Class<?>... types) {
    return new EventFake(resolve(app), Set.of(types), Set.of());
  }

  /// Fakes all events except those assignable to any of `types`.
  public static EventFake except(Application app, Class<?>... types) {
    return new EventFake(resolve(app), Set.of(), Set.of(types));
  }

  private static EventDispatcher resolve(Application app) {
    EventDispatcher[] holder = new EventDispatcher[1];
    app.run(() -> holder[0] = EventDispatcher.KEY.get());
    return holder[0];
  }

  boolean intercepts(Object event) {
    if (!onlyTypes.isEmpty()) {
      for (Class<?> t : onlyTypes) {
        if (t.isInstance(event)) {
          return true;
        }
      }
      return false;
    }
    if (!exceptTypes.isEmpty()) {
      for (Class<?> t : exceptTypes) {
        if (t.isInstance(event)) {
          return false;
        }
      }
    }
    return true;
  }

  void record(Object event) {
    recorded.add(event);
  }

  public <E> List<E> dispatched(Class<E> type) {
    List<E> out = new ArrayList<>();
    for (Object e : recorded) {
      if (type.isInstance(e)) {
        out.add(type.cast(e));
      }
    }
    return List.copyOf(out);
  }

  public <E> void assertDispatched(Class<E> type) {
    if (dispatched(type).isEmpty()) {
      throw new AssertionError("expected event " + type.getSimpleName() + " to be dispatched");
    }
  }

  public <E> void assertDispatched(Class<E> type, Predicate<E> predicate) {
    for (E event : dispatched(type)) {
      if (predicate.test(event)) {
        return;
      }
    }
    throw new AssertionError(
        "expected event " + type.getSimpleName() + " matching predicate to be dispatched");
  }

  public <E> void assertDispatchedTimes(Class<E> type, int expected) {
    int actual = dispatched(type).size();
    if (actual != expected) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " dispatched " + expected + " times, got " + actual);
    }
  }

  public <E> void assertNotDispatched(Class<E> type) {
    List<E> matches = dispatched(type);
    if (!matches.isEmpty()) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " not to be dispatched, got " + matches.size());
    }
  }

  public <E> void assertNotDispatched(Class<E> type, Predicate<E> predicate) {
    for (E event : dispatched(type)) {
      if (predicate.test(event)) {
        throw new AssertionError(
            "expected no " + type.getSimpleName() + " matching predicate to be dispatched");
      }
    }
  }

  public void assertNothingDispatched() {
    if (!recorded.isEmpty()) {
      throw new AssertionError("expected no events dispatched, got " + recorded.size());
    }
  }

  @Override
  public void close() {
    dispatcher.installFake(null);
  }
}
