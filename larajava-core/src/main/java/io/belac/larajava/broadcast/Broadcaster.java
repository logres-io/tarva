package io.belac.larajava.broadcast;

/// Transport backend for [BroadcastManager] (`memory`/`reverb`, `redis`, `log`, `null`).
public interface Broadcaster extends AutoCloseable {

  void publish(BroadcastMessage message);

  @Override
  default void close() {}
}
