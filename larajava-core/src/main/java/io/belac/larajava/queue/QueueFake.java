package io.belac.larajava.queue;

import io.belac.larajava.foundation.Application;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/// Per-application queue fake for tests, matching Laravel's `Queue::fake()`, Go's `queuetest`, and
/// [io.belac.larajava.event.EventFake]. Closes cleanly to restore real dispatching.
public final class QueueFake implements AutoCloseable {

  private final QueueManager manager;
  private final Set<Class<?>> onlyTypes;
  private final Set<Class<?>> exceptTypes;
  private final CopyOnWriteArrayList<DispatchedJob> recorded = new CopyOnWriteArrayList<>();

  private QueueFake(
      QueueManager manager, Set<Class<?>> onlyTypes, Set<Class<?>> exceptTypes) {
    this.manager = manager;
    this.onlyTypes = onlyTypes;
    this.exceptTypes = exceptTypes;
    manager.installFake(this);
  }

  /// Fakes every job dispatched through `app`.
  public static QueueFake on(Application app) {
    return new QueueFake(resolve(app), Set.of(), Set.of());
  }

  /// Fakes only jobs whose payload is assignable to any of `types`; all others dispatch normally.
  public static QueueFake only(Application app, Class<?>... types) {
    return new QueueFake(resolve(app), Set.of(types), Set.of());
  }

  /// Fakes all jobs except those whose payload is assignable to any of `types`.
  public static QueueFake except(Application app, Class<?>... types) {
    return new QueueFake(resolve(app), Set.of(), Set.of(types));
  }

  private static QueueManager resolve(Application app) {
    QueueManager[] holder = new QueueManager[1];
    app.run(() -> holder[0] = QueueManager.KEY.get());
    return holder[0];
  }

  boolean intercepts(Object payload) {
    if (!onlyTypes.isEmpty()) {
      for (Class<?> t : onlyTypes) {
        if (t.isInstance(payload)) {
          return true;
        }
      }
      return false;
    }
    if (!exceptTypes.isEmpty()) {
      for (Class<?> t : exceptTypes) {
        if (t.isInstance(payload)) {
          return false;
        }
      }
    }
    return true;
  }

  void record(DispatchedJob job) {
    recorded.add(job);
  }

  /// All recorded dispatches in dispatch order.
  public List<DispatchedJob> all() {
    return List.copyOf(recorded);
  }

  /// Recorded dispatches matching `type`, with queue/connection/delay metadata.
  public List<DispatchedJob> dispatched(Class<?> type) {
    List<DispatchedJob> out = new ArrayList<>();
    for (DispatchedJob job : recorded) {
      if (type.isInstance(job.payload())) {
        out.add(job);
      }
    }
    return List.copyOf(out);
  }

  /// Recorded payloads matching `type`.
  public <P> List<P> pushed(Class<P> type) {
    List<P> out = new ArrayList<>();
    for (DispatchedJob job : recorded) {
      if (type.isInstance(job.payload())) {
        out.add(type.cast(job.payload()));
      }
    }
    return List.copyOf(out);
  }

  public <P> void assertPushed(Class<P> type) {
    if (pushed(type).isEmpty()) {
      throw new AssertionError("expected job " + type.getSimpleName() + " to be pushed");
    }
  }

  public <P> void assertPushed(Class<P> type, Predicate<P> predicate) {
    for (P payload : pushed(type)) {
      if (predicate.test(payload)) {
        return;
      }
    }
    throw new AssertionError(
        "expected job " + type.getSimpleName() + " matching predicate to be pushed");
  }

  public <P> void assertPushedOn(String queue, Class<P> type) {
    for (DispatchedJob job : dispatched(type)) {
      if (job.queue().equals(queue)) {
        return;
      }
    }
    throw new AssertionError(
        "expected job " + type.getSimpleName() + " to be pushed on queue '" + queue + "'");
  }

  public <P> void assertPushedOn(String queue, Class<P> type, Predicate<P> predicate) {
    for (DispatchedJob job : dispatched(type)) {
      if (job.queue().equals(queue) && predicate.test(type.cast(job.payload()))) {
        return;
      }
    }
    throw new AssertionError(
        "expected job "
            + type.getSimpleName()
            + " matching predicate to be pushed on queue '"
            + queue
            + "'");
  }

  public <P> void assertPushedWithDelay(Class<P> type, Duration expectedDelay) {
    for (DispatchedJob job : dispatched(type)) {
      if (job.delay().equals(expectedDelay)) {
        return;
      }
    }
    throw new AssertionError(
        "expected job " + type.getSimpleName() + " to be pushed with delay " + expectedDelay);
  }

  public <P> void assertPushedTimes(Class<P> type, int expected) {
    int actual = pushed(type).size();
    if (actual != expected) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " pushed " + expected + " times, got " + actual);
    }
  }

  public <P> void assertNotPushed(Class<P> type) {
    List<P> matches = pushed(type);
    if (!matches.isEmpty()) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " not to be pushed, got " + matches.size());
    }
  }

  public <P> void assertNotPushed(Class<P> type, Predicate<P> predicate) {
    for (P payload : pushed(type)) {
      if (predicate.test(payload)) {
        throw new AssertionError(
            "expected no " + type.getSimpleName() + " matching predicate to be pushed");
      }
    }
  }

  public void assertNothingPushed() {
    if (!recorded.isEmpty()) {
      throw new AssertionError("expected no jobs pushed, got " + recorded.size());
    }
  }

  @Override
  public void close() {
    manager.installFake(null);
  }
}
