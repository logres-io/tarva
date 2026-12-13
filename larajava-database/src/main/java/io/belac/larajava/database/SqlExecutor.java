package io.belac.larajava.database;

/// The database backend: statements on a pooled connection each, and transactions on one held
/// connection. JDBC through Larajava's own pool ([JdbcExecutor]), or the Vert.x SQL client
/// (`larajava-database-vertx`), behind the same blocking API.
public interface SqlExecutor extends SqlRunner, AutoCloseable {

  /// Takes a connection and starts a transaction on it.
  SqlSession begin();

  boolean isClosed();

  @Override
  void close();
}
