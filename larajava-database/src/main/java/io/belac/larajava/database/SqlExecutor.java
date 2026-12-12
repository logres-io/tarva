package io.belac.larajava.database;

/// The database backend: statements on a pooled connection each, and transactions on one held
/// connection. JDBC with HikariCP today ([JdbcExecutor]); the seam for a Vert.x SQL client
/// backend, so the two can be benchmarked behind the same blocking API.
public interface SqlExecutor extends SqlRunner, AutoCloseable {

  /// Takes a connection and starts a transaction on it.
  SqlSession begin();

  boolean isClosed();

  @Override
  void close();
}
