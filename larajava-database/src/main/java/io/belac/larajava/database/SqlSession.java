package io.belac.larajava.database;

/// One connection with an open transaction, used by one thread.
public interface SqlSession extends SqlRunner, AutoCloseable {

  void savepoint(String name);

  void rollbackToSavepoint(String name);

  void releaseSavepoint(String name);

  void commit();

  /// Rolls back if the transaction is still open; otherwise does nothing.
  void rollback();

  /// Gives the connection back. A connection whose transaction could not be ended is discarded.
  @Override
  void close();
}
