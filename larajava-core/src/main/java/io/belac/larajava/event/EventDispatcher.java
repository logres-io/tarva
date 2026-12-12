package io.belac.larajava.event;

import io.belac.larajava.foundation.AfterCommit;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.ServiceKey;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Application event dispatcher bound via [EventDispatcher#KEY]. Supports concrete and interface
/// listeners, transaction after-commit deferral (via [AfterCommit]), background dispatch, and
/// per-application [EventFake] isolation for tests.
public final class EventDispatcher {

  public static final ServiceKey<EventDispatcher> KEY = ServiceKey.create("events");

  private static final Logger LOG = LoggerFactory.getLogger(EventDispatcher.class);

  private final List<ListenerRegistration<?>> registrations;
  private volatile @Nullable EventFake fake;

  public EventDispatcher(List<ListenerRegistration<?>> registrations) {
    this.registrations = List.copyOf(registrations);
  }

  public static EventDispatcherBuilder builder() {
    return new EventDispatcherBuilder();
  }

  public static EventDispatcher boot(BootContext ctx) {
    return new EventDispatcher(List.of());
  }

  /// Dispatches `event` to all matching listeners in registration order. Outside a database
  /// transaction (or for [AtDispatchEvent] / `listenAtDispatch` listeners), listeners run
  /// immediately and any exception stops the chain and propagates. Inside a transaction, regular
  /// listeners are deferred until the outermost transaction commits and discarded on rollback.
  public void dispatch(Object event) {
    EventFake activeFake = fake;
    boolean inTx = AfterCommit.isActive();
    boolean forceImmediate = event instanceof AtDispatchEvent;
    if (activeFake != null && activeFake.intercepts(event)) {
      if (inTx && !forceImmediate) {
        AfterCommit.runOrDefer(() -> activeFake.record(event));
      } else {
        activeFake.record(event);
      }
      return;
    }

    List<ListenerRegistration<?>> deferred = null;
    for (ListenerRegistration<?> reg : registrations) {
      if (!reg.matches(event)) {
        continue;
      }
      if (!inTx || forceImmediate || reg.atDispatch()) {
        invokeOrRethrow(reg, event);
      } else {
        if (deferred == null) {
          deferred = new ArrayList<>(4);
        }
        deferred.add(reg);
      }
    }
    if (deferred != null) {
      List<ListenerRegistration<?>> toRun = deferred;
      AfterCommit.runOrDefer(() -> runDeferred(toRun, event));
    }
  }

  /// Dispatches `event` on a background virtual thread (after commit if inside a transaction).
  public void dispatchInBackground(Object event) {
    EventFake activeFake = fake;
    boolean inTx = AfterCommit.isActive();
    boolean forceImmediate = event instanceof AtDispatchEvent;
    if (activeFake != null && activeFake.intercepts(event)) {
      if (inTx && !forceImmediate) {
        AfterCommit.runOrDefer(() -> activeFake.record(event));
      } else {
        activeFake.record(event);
      }
      return;
    }
    Runnable task = () -> {
      if (Current.hasApp()) {
        Current.app().background(() -> runBackground(event));
      } else {
        Thread.startVirtualThread(() -> runBackground(event));
      }
    };
    if (inTx && !forceImmediate) {
      AfterCommit.runOrDefer(task);
    } else {
      task.run();
    }
  }

  void installFake(@Nullable EventFake eventFake) {
    this.fake = eventFake;
  }

  private void runDeferred(List<ListenerRegistration<?>> listeners, Object event) {
    for (ListenerRegistration<?> reg : listeners) {
      try {
        reg.invoke(event);
      } catch (Exception e) {
        LOG.atError()
            .setMessage("after-commit event listener failed")
            .addKeyValue("event", event.getClass().getName())
            .setCause(e)
            .log();
        return;
      }
    }
  }

  private void runBackground(Object event) {
    for (ListenerRegistration<?> reg : registrations) {
      if (!reg.matches(event)) {
        continue;
      }
      try {
        reg.invoke(event);
      } catch (Exception e) {
        LOG.atError()
            .setMessage("background event listener failed")
            .addKeyValue("event", event.getClass().getName())
            .setCause(e)
            .log();
        return;
      }
    }
  }

  private static void invokeOrRethrow(ListenerRegistration<?> reg, Object event) {
    try {
      reg.invoke(event);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(
          "event listener failed for " + event.getClass().getSimpleName(), e);
    }
  }
}
