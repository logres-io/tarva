package dev.seroni.database;

import org.jspecify.annotations.Nullable;

/// The database backend: statements on a pooled connection each, and transactions on one held
/// connection. JDBC through Seroni's own pool ([JdbcExecutor]), or the Vert.x SQL client
/// (`seroni-database-vertx`), behind the same blocking API.
public interface SqlExecutor extends SqlRunner, AutoCloseable {

  /// Takes a connection and starts a transaction on it.
  SqlSession begin();

  /// Live connection-pool metrics when backed by [ConnectionPool], or `null` otherwise.
  default @Nullable PoolStats poolStats() {
    return null;
  }

  boolean isClosed();

  @Override
  void close();
}
