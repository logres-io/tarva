package io.belac.larajava.database.vertx;

import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.ExecResult;
import io.belac.larajava.database.QueryLog;
import io.belac.larajava.database.RowSink;
import io.vertx.core.Future;
import io.vertx.mysqlclient.MySQLClient;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.RowSet;
import io.vertx.sqlclient.SqlClient;
import io.vertx.sqlclient.Tuple;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;

/// Shared statement execution logic for pooled queries ([VertxSqlExecutor]) and transaction-scoped
/// connections ([VertxSqlSession]).
final class VertxSqlOps {

  private final Dialect dialect;
  private final boolean postgres;
  private final boolean mysql;
  private final String connectionName;

  VertxSqlOps(Dialect dialect) {
    this.dialect = dialect;
    this.postgres = dialect == Dialect.POSTGRES;
    this.mysql = dialect == Dialect.MYSQL || dialect == Dialect.MARIADB;
    this.connectionName = "vertx-" + dialect.name().toLowerCase(Locale.ROOT);
  }

  Dialect dialect() {
    return dialect;
  }

  void query(SqlClient client, String sql, @Nullable Object[] args, RowSink sink) {
    long started = QueryLog.started();
    try {
      String wireSql = wireSql(sql);
      Tuple tuple = VertxTuples.bind(args, dialect);
      RowSet<Row> rows = await(sql, client.preparedQuery(wireSql).execute(tuple));
      Iterator<Row> it = rows.iterator();
      if (it.hasNext()) {
        VertxRow adapter = new VertxRow(rows.columnsNames(), it.next());
        while (sink.accept(adapter) && it.hasNext()) {
          adapter.moveTo(it.next());
        }
      }
    } finally {
      QueryLog.ran(sql, started, connectionName);
    }
  }

  ExecResult update(SqlClient client, String sql, @Nullable Object[] args) {
    long started = QueryLog.started();
    try {
      String wireSql = wireSql(sql);
      Tuple tuple = VertxTuples.bind(args, dialect);
      RowSet<Row> result = await(sql, client.preparedQuery(wireSql).execute(tuple));
      long affected = Math.max(0L, result.rowCount());
      long lastId = 0L;
      if (mysql) {
        Long generated = result.property(MySQLClient.LAST_INSERTED_ID);
        if (generated != null) {
          lastId = generated;
        }
      }
      return new ExecResult(affected, lastId);
    } finally {
      QueryLog.ran(sql, started, connectionName);
    }
  }

  void script(SqlClient client, String sql) {
    long started = QueryLog.started();
    try {
      await(sql, client.query(sql).execute());
    } finally {
      QueryLog.ran(sql, started, connectionName);
    }
  }

  void ran(String sql, long started) {
    QueryLog.ran(sql, started, connectionName);
  }

  /// Parks the calling virtual thread until the event loop completes `future`. The thread is
  /// unparked straight from the completion; there is no `CompletableFuture` in between.
  <T> T await(String sql, Future<T> future) {
    Thread waiter = Thread.currentThread();
    future.onComplete(done -> LockSupport.unpark(waiter));
    while (!future.isComplete()) {
      LockSupport.park(future);
      if (Thread.interrupted()) {
        Thread.currentThread().interrupt();
        throw VertxExceptions.translate(
            sql, new InterruptedException("interrupted while waiting for the database"), dialect);
      }
    }
    if (future.succeeded()) {
      return future.result();
    }
    throw VertxExceptions.translate(sql, future.cause(), dialect);
  }

  private String wireSql(String sql) {
    return postgres ? PlaceholderRewriter.toPostgres(sql) : sql;
  }
}
