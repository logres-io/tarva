package io.belac.larajava.database;

import java.sql.Connection;
import java.sql.SQLException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// A transaction on one pooled connection.
///
/// SQLite transactions are run with SQL (`begin immediate`, `commit`, `rollback`): an immediate
/// transaction takes the write lock up front, so two writers wait on `busy_timeout` rather
/// than fail when one upgrades a read lock. sqlite-jdbc's own `commit()` would also start the
/// next transaction at once. Other databases use the JDBC calls.
final class JdbcSession implements SqlSession {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  private final JdbcExecutor executor;
  private final Jdbc jdbc;
  private final Connection connection;
  private final boolean sqlite;
  private boolean open = true;

  JdbcSession(JdbcExecutor executor, Jdbc jdbc, Connection connection) {
    this.executor = executor;
    this.jdbc = jdbc;
    this.connection = connection;
    this.sqlite = jdbc.dialect() == Dialect.SQLITE;
  }

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {
    jdbc.query(connection, sql, args, sink);
  }

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    return jdbc.update(connection, sql, args);
  }

  @Override
  public void script(String sql) {
    jdbc.script(connection, sql);
  }

  @Override
  public void savepoint(String name) {
    jdbc.script(connection, "savepoint " + name);
  }

  @Override
  public void rollbackToSavepoint(String name) {
    jdbc.script(connection, "rollback to savepoint " + name);
  }

  @Override
  public void releaseSavepoint(String name) {
    jdbc.script(connection, "release savepoint " + name);
  }

  @Override
  public void commit() {
    end(true);
  }

  @Override
  public void rollback() {
    if (open) {
      end(false);
    }
  }

  private void end(boolean commit) {
    String sql = commit ? "commit" : "rollback";
    if (sqlite) {
      jdbc.script(connection, sql);
    } else {
      long started = System.nanoTime();
      try {
        if (commit) {
          connection.commit();
        } else {
          connection.rollback();
        }
      } catch (SQLException e) {
        throw QueryException.of(sql, e, jdbc.dialect());
      } finally {
        jdbc.ran(sql, started);
      }
    }
    open = false;
  }

  @Override
  public void close() {
    if (open) {
      executor.discard(connection);
      return;
    }
    try {
      connection.close();
    } catch (SQLException e) {
      // The transaction has ended; failing to hand back the connection must not fail it.
      LOG.atWarn().setMessage("returning a connection to the pool failed").setCause(e).log();
    }
  }
}
