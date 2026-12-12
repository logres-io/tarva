package io.belac.larajava.database;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// One debug event per statement: `query ran` with `sql`, `duration_ms` and `connection`.
/// Bound values are never logged.
public final class QueryLog {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  private QueryLog() {}

  public static void ran(String sql, long startedNanos, String connection) {
    if (LOG.isDebugEnabled()) {
      LOG.atDebug()
          .setMessage("query ran")
          .addKeyValue("sql", sql)
          .addKeyValue("duration_ms", (System.nanoTime() - startedNanos) / 1_000_000.0)
          .addKeyValue("connection", connection)
          .log();
    }
  }
}
