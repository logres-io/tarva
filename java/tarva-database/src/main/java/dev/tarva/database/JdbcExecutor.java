package dev.tarva.database;

import dev.tarva.concurrent.Threads;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// JDBC on virtual threads, through [ConnectionPool]. A statement outside a transaction
/// borrows a connection for just that statement, so a slow query never keeps other readers
/// from the pool; a transaction holds one connection from `begin` to its end.
final class JdbcExecutor implements SqlExecutor {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);
  private static final Object[] NO_ARGS = {};

  private final ConnectionPool pool;
  private final Jdbc jdbc;
  private final @Nullable StatementCache statementCache;

  private JdbcExecutor(ConnectionPool pool, Jdbc jdbc, @Nullable StatementCache statementCache) {
    this.pool = pool;
    this.jdbc = jdbc;
    this.statementCache = statementCache;
  }

  static JdbcExecutor open(DatabaseConfig config, Threads threads) {
    return open(config, threads, null);
  }

  static JdbcExecutor open(
      DatabaseConfig config, Threads threads, @Nullable SharedConnectionLimit limit) {
    DatabaseUrl url = config.url();
    Dialect dialect = url.dialect();
    Properties driver = new Properties();
    if (url.username() != null) {
      driver.setProperty("user", url.username());
    }
    if (url.password() != null) {
      driver.setProperty("password", url.password());
    }
    StatementCache cache = null;
    // A borrower opens its own connection, so the driver must give up within the time a
    // borrower is prepared to wait.
    long timeoutSeconds = Math.max(1, config.connectionTimeout().toSeconds());
    if (dialect == Dialect.SQLITE) {
      // sqlite-jdbc applies these pragmas to every connection it opens. With WAL, readers run
      // beside the one writer, so the pool can hold several connections (one if WAL did not
      // take, below); transactions begin IMMEDIATE (see JdbcSession), so writers queue on
      // busy_timeout instead of failing.
      driver.setProperty("journal_mode", "WAL");
      driver.setProperty("foreign_keys", "true");
      driver.setProperty("busy_timeout", "5000");
      if (config.statementCacheSize() > 0) {
        cache = new StatementCache(config.statementCacheSize());
      }
    } else if (dialect == Dialect.POSTGRES) {
      // pgjdbc keeps its own cache of prepared statements; Tarva's cache on top of it
      // measured 3-4% slower, so it is used for SQLite only.
      driver.setProperty(
          "preparedStatementCacheQueries", String.valueOf(config.statementCacheSize()));
      driver.setProperty("loginTimeout", String.valueOf(timeoutSeconds));
    } else if (dialect == Dialect.MYSQL || dialect == Dialect.MARIADB) {
      if (config.statementCacheSize() > 0) {
        driver.setProperty("cachePrepStmts", "true");
        driver.setProperty("prepStmtCacheSize", String.valueOf(config.statementCacheSize()));
        driver.setProperty("prepStmtCacheSqlLimit", String.valueOf(StatementCache.MAX_SQL_LENGTH));
      }
      driver.setProperty("connectTimeout", String.valueOf(timeoutSeconds * 1000));
    }
    ConnectionPool pool;
    try {
      // Connections open when first needed, as in Laravel: a database that is down must not
      // stop the app booting.
      pool =
          new ConnectionPool(
              url.jdbcUrl(),
              driver,
              config.maxConnections(),
              config.minIdle(),
              config.connectionTimeout(),
              config.idleTimeout(),
              config.maxLifetime(),
              config.keepaliveTime(),
              config.leakDetectionThreshold(),
              threads,
              limit);
    } catch (SQLException e) {
      throw new IllegalStateException(
          "no JDBC driver for " + dialect.name().toLowerCase(Locale.ROOT) + " is on the class path",
          e);
    }
    JdbcExecutor executor = new JdbcExecutor(pool, new Jdbc(dialect, cache), cache);
    if (dialect == Dialect.SQLITE && config.maxConnections() > 1) {
      executor.oneConnectionUnlessWal();
    }
    return executor;
  }

  @Nullable StatementCache statementCache() {
    return statementCache;
  }

  /// Without WAL a SQLite file allows no reader beside a writer, so more than one connection
  /// would only turn waits into `SQLITE_BUSY` errors. WAL can fail to turn on, for example on a
  /// network file system.
  private void oneConnectionUnlessWal() {
    MappingSink<String> mode = new MappingSink<>(RowMapper.of(String.class), true);
    query("pragma journal_mode", NO_ARGS, mode);
    if (!"wal".equalsIgnoreCase(mode.first())) {
      pool.limitToOne();
      LOG.atWarn()
          .setMessage("SQLite is not in WAL mode, so the pool keeps one connection")
          .addKeyValue("journal_mode", mode.first())
          .log();
    }
  }

  private PooledConnection acquire(String sql) {
    try {
      return pool.acquire();
    } catch (SQLException e) {
      throw QueryException.of(sql, e, jdbc.dialect());
    }
  }

  /// Hands a connection back after a statement outside a transaction. One the driver closed
  /// because the statement failed on the network is thrown away instead.
  private void finish(PooledConnection pooled, boolean ok) {
    if (ok || !isClosed(pooled.connection)) {
      pool.release(pooled);
    } else {
      discard(pooled);
    }
  }

  /// Hands back the connection of a transaction that has ended.
  void finishTransaction(PooledConnection pooled) {
    if (jdbc.dialect() != Dialect.SQLITE) {
      try {
        pooled.connection.setAutoCommit(true); // the transaction is over: no round trip
      } catch (SQLException e) {
        discard(pooled);
        return;
      }
    }
    pool.release(pooled);
  }

  private static boolean isClosed(Connection c) {
    try {
      return c.isClosed();
    } catch (SQLException e) {
      return true;
    }
  }

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {
    PooledConnection pooled = acquire(sql);
    boolean ok = false;
    try {
      jdbc.query(pooled.connection, sql, args, sink);
      ok = true;
    } finally {
      finish(pooled, ok);
    }
  }

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    PooledConnection pooled = acquire(sql);
    boolean ok = false;
    try {
      ExecResult result = jdbc.update(pooled.connection, sql, args);
      ok = true;
      return result;
    } finally {
      finish(pooled, ok);
    }
  }

  @Override
  public void script(String sql) {
    PooledConnection pooled = acquire(sql);
    boolean ok = false;
    try {
      jdbc.script(pooled.connection, sql);
      ok = true;
    } finally {
      finish(pooled, ok);
    }
  }

  @Override
  public SqlSession begin() {
    boolean sqlite = jdbc.dialect() == Dialect.SQLITE;
    String sql = sqlite ? "begin immediate" : "begin";
    PooledConnection pooled = acquire(sql);
    try {
      if (sqlite) {
        jdbc.script(pooled.connection, sql);
      } else {
        long started = QueryLog.started();
        pooled.connection.setAutoCommit(false);
        jdbc.ran(sql, started);
      }
    } catch (SQLException e) {
      discard(pooled);
      throw QueryException.of(sql, e, jdbc.dialect());
    } catch (RuntimeException e) {
      discard(pooled);
      throw e;
    }
    return new JdbcSession(this, jdbc, pooled);
  }

  /// Closes a connection whose state is unknown instead of returning it to the pool.
  void discard(PooledConnection pooled) {
    if (statementCache != null) {
      statementCache.evict(pooled.connection);
    }
    pool.discard(pooled);
  }

  @Override
  public PoolStats poolStats() {
    return pool.stats();
  }

  @Override
  public boolean isClosed() {
    return pool.isClosed();
  }

  @Override
  public void close() {
    if (statementCache != null) {
      statementCache.closeAll();
    }
    pool.close();
  }
}
