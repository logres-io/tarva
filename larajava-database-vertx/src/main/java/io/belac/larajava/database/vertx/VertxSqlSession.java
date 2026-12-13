package io.belac.larajava.database.vertx;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.ExecResult;
import io.belac.larajava.database.QueryLog;
import io.belac.larajava.database.RowSink;
import io.belac.larajava.database.SqlSession;
import io.vertx.sqlclient.SqlConnection;
import io.vertx.sqlclient.Transaction;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Transaction-scoped [SqlSession] backed by a checked-out Vert.x [SqlConnection] and
/// [Transaction].
final class VertxSqlSession implements SqlSession {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  private final VertxSqlOps ops;
  private final SqlConnection connection;
  private final Transaction transaction;
  private boolean open = true;

  VertxSqlSession(VertxSqlOps ops, SqlConnection connection, Transaction transaction) {
    this.ops = ops;
    this.connection = connection;
    this.transaction = transaction;
  }

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {
    ops.query(connection, sql, args, sink);
  }

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    return ops.update(connection, sql, args);
  }

  @Override
  public void script(String sql) {
    ops.script(connection, sql);
  }

  @Override
  public void savepoint(String name) {
    ops.script(connection, "savepoint " + name);
  }

  @Override
  public void rollbackToSavepoint(String name) {
    ops.script(connection, "rollback to savepoint " + name);
  }

  @Override
  public void releaseSavepoint(String name) {
    ops.script(connection, "release savepoint " + name);
  }

  @Override
  public void commit() {
    long started = QueryLog.started();
    try {
      ops.await("commit", transaction.commit());
      open = false;
    } finally {
      ops.ran("commit", started);
    }
  }

  @Override
  public void rollback() {
    if (!open) {
      return;
    }
    long started = QueryLog.started();
    try {
      ops.await("rollback", transaction.rollback());
      open = false;
    } finally {
      ops.ran("rollback", started);
    }
  }

  @Override
  public void close() {
    // The connection goes back to the pool on the event loop; this thread has no reason to
    // wait for that.
    connection
        .close()
        .onFailure(
            e ->
                LOG.atWarn()
                    .setMessage("returning a Vert.x connection to the pool failed")
                    .setCause(e)
                    .log());
  }
}
