package io.belac.larajava.database.vertx;

import io.belac.larajava.database.DatabaseFailure;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.QueryException;
import io.vertx.mysqlclient.MySQLException;
import io.vertx.pgclient.PgException;
import io.vertx.sqlclient.ClosedConnectionException;
import io.vertx.sqlclient.DatabaseException;
import java.io.IOException;
import java.net.ConnectException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/// Translates Vert.x SQL client failures into [QueryException] with accurate [DatabaseFailure]
/// classification, never exposing bound parameter values.
final class VertxExceptions {

  private VertxExceptions() {}

  static QueryException translate(String sql, Throwable error, Dialect dialect) {
    Throwable cause = unwrap(error);
    if (cause instanceof QueryException qe) {
      return qe;
    }
    return new QueryException(sql, classify(cause, dialect), cause);
  }

  static DatabaseFailure classify(Throwable cause, Dialect dialect) {
    if (cause instanceof PgException pg) {
      return DatabaseFailure.classifySqlState(pg.getSqlState(), 0, Dialect.POSTGRES);
    }
    if (cause instanceof MySQLException my) {
      return DatabaseFailure.classifySqlState(my.getSqlState(), my.getErrorCode(), dialect);
    }
    if (cause instanceof DatabaseException db) {
      return DatabaseFailure.classifySqlState(db.getSqlState(), db.getErrorCode(), dialect);
    }
    if (isConnectionFailure(cause)) {
      return DatabaseFailure.CONNECTION_FAILURE;
    }
    return DatabaseFailure.OTHER;
  }

  private static Throwable unwrap(Throwable error) {
    Throwable current = error;
    while (current instanceof ExecutionException && current.getCause() != null) {
      current = current.getCause();
    }
    return current;
  }

  private static boolean isConnectionFailure(@Nullable Throwable error) {
    Throwable cur = error;
    while (cur != null) {
      if (cur instanceof ClosedConnectionException
          || cur instanceof ConnectException
          || cur instanceof IOException
          || cur instanceof TimeoutException) {
        return true;
      }
      String msg = cur.getMessage();
      if (msg != null) {
        String lower = msg.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("connection refused")
            || lower.contains("pool closed")
            || lower.contains("connection is not active")
            || lower.contains("connection closed")
            || lower.contains("timeout")) {
          return true;
        }
      }
      cur = cur.getCause();
    }
    return false;
  }
}
