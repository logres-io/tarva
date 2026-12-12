package io.belac.larajava.foundation;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Config;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// What a service factory gets at boot: config, the clock, the threads, and the services built
/// before it.
public final class BootContext {

  private final Config config;
  private final InstantSource clock;
  private final Threads threads;
  private final Map<ServiceKey<?>, Object> built = new HashMap<>();
  private final List<Runnable> closers = new ArrayList<>();

  BootContext(Config config, InstantSource clock, Threads threads) {
    this.config = config;
    this.clock = clock;
    this.threads = threads;
  }

  public Config config() {
    return config;
  }

  public InstantSource clock() {
    return clock;
  }

  public Threads threads() {
    return threads;
  }

  /// Services registered earlier with `withServices`.
  public <S> S service(ServiceKey<S> key) {
    Object v = built.get(key);
    if (v == null) {
      throw new IllegalStateException(key + " is not built yet: register it before this one");
    }
    @SuppressWarnings("unchecked")
    S s = (S) v;
    return s;
  }

  /// Services registered earlier with `withServices`, or `null` if not registered.
  public <S> @Nullable S findService(ServiceKey<S> key) {
    Object v = built.get(key);
    if (v == null) {
      return null;
    }
    @SuppressWarnings("unchecked")
    S s = (S) v;
    return s;
  }

  /// Registers work to run when the application closes, such as closing a connection pool.
  /// Hooks run in reverse order of registration, before the thread pools stop.
  public void onClose(Runnable hook) {
    closers.add(hook);
  }

  List<Runnable> closers() {
    return List.copyOf(closers);
  }

  <S> void put(ServiceKey<S> key, S value) {
    built.put(key, value);
  }
}
