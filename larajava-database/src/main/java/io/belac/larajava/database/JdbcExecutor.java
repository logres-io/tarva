package io.belac.larajava.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariConfigMXBean;
import com.zaxxer.hikari.HikariDataSource;
import io.belac.larajava.concurrent.Threads;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// JDBC through a HikariCP pool that starts no platform threads: its helpers are virtual
/// threads and its housekeeping runs on the application's scheduler.
final class JdbcExecutor implements SqlExecutor {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);
  private static final Object[] NO_ARGS = {};

  private final HikariDataSource pool;
  private final Jdbc jdbc;
  private final @Nullable StatementCache statementCache;

  private JdbcExecutor(
      HikariDataSource pool, Jdbc jdbc, @Nullable StatementCache statementCache) {
    this.pool = pool;
    this.jdbc = jdbc;
    this.statementCache = statementCache;
  }

  static JdbcExecutor open(DatabaseConfig config, Threads threads) {
    DatabaseUrl url = config.url();
    HikariConfig hikari = new HikariConfig();
    hikari.setPoolName("larajava-" + url.dialect().name().toLowerCase(Locale.ROOT));
    hikari.setJdbcUrl(url.jdbcUrl());
    if (url.username() != null) {
      hikari.setUsername(url.username());
    }
    if (url.password() != null) {
      hikari.setPassword(url.password());
    }
    hikari.setMaximumPoolSize(config.maxConnections());
    hikari.setMinimumIdle(config.minIdle());
    hikari.setConnectionTimeout(config.connectionTimeout().toMillis());
    hikari.setIdleTimeout(config.idleTimeout().toMillis());
    hikari.setThreadFactory(Threads.virtual("hikari"));
    hikari.setScheduledExecutor(threads.scheduler());
    hikari.setRegisterMbeans(false);
    // Connect lazily, as Laravel does: a database that is down must not stop the app booting.
    hikari.setInitializationFailTimeout(-1);
    StatementCache cache = null;
    if (url.dialect() == Dialect.SQLITE) {
      // sqlite-jdbc applies these pragmas to every connection it opens. With WAL, readers run
      // beside the one writer, so the pool can hold several connections (one if WAL did not
      // take, below); transactions begin IMMEDIATE (see JdbcSession), so writers queue on
      // busy_timeout instead of failing.
      hikari.addDataSourceProperty("journal_mode", "WAL");
      hikari.addDataSourceProperty("foreign_keys", "true");
      hikari.addDataSourceProperty("busy_timeout", "5000");
      if (config.statementCacheSize() > 0) {
        cache = new StatementCache(config.statementCacheSize());
      }
    } else if (url.dialect() == Dialect.POSTGRES) {
      hikari.addDataSourceProperty(
          "preparedStatementCacheQueries", String.valueOf(config.statementCacheSize()));
    } else if ((url.dialect() == Dialect.MYSQL || url.dialect() == Dialect.MARIADB)
        && config.statementCacheSize() > 0) {
      hikari.addDataSourceProperty("cachePrepStmts", "true");
      hikari.addDataSourceProperty(
          "prepStmtCacheSize", String.valueOf(config.statementCacheSize()));
      hikari.addDataSourceProperty(
          "prepStmtCacheSqlLimit", String.valueOf(StatementCache.MAX_SQL_LENGTH));
    }
    JdbcExecutor executor =
        new JdbcExecutor(new HikariDataSource(hikari), new Jdbc(url.dialect(), cache), cache);
    if (url.dialect() == Dialect.SQLITE && config.maxConnections() > 1) {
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
      HikariConfigMXBean settings = pool.getHikariConfigMXBean();
      settings.setMinimumIdle(Math.min(1, settings.getMinimumIdle()));
      settings.setMaximumPoolSize(1);
      LOG.atWarn()
          .setMessage("SQLite is not in WAL mode, so the pool keeps one connection")
          .addKeyValue("journal_mode", mode.first())
          .log();
    }
  }

  private Connection connection(String sql) {
    try {
      return pool.getConnection();
    } catch (SQLException e) {
      throw QueryException.of(sql, e, jdbc.dialect());
    }
  }

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {
    try (Connection c = connection(sql)) {
      jdbc.query(c, sql, args, sink);
    } catch (SQLException e) {
      throw QueryException.of(sql, e, jdbc.dialect());
    }
  }

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    try (Connection c = connection(sql)) {
      return jdbc.update(c, sql, args);
    } catch (SQLException e) {
      throw QueryException.of(sql, e, jdbc.dialect());
    }
  }

  @Override
  public void script(String sql) {
    try (Connection c = connection(sql)) {
      jdbc.script(c, sql);
    } catch (SQLException e) {
      throw QueryException.of(sql, e, jdbc.dialect());
    }
  }

  @Override
  public SqlSession begin() {
    boolean sqlite = jdbc.dialect() == Dialect.SQLITE;
    String sql = sqlite ? "begin immediate" : "begin";
    Connection c = connection(sql);
    try {
      if (sqlite) {
        jdbc.script(c, sql);
      } else {
        long started = System.nanoTime();
        c.setAutoCommit(false);
        jdbc.ran(sql, started);
      }
    } catch (SQLException e) {
      discard(c);
      throw QueryException.of(sql, e, jdbc.dialect());
    } catch (RuntimeException e) {
      discard(c);
      throw e;
    }
    return new JdbcSession(this, jdbc, c);
  }

  /// Closes a connection whose state is unknown instead of returning it to the pool.
  void discard(Connection c) {
    if (statementCache != null) {
      statementCache.evict(c);
    }
    pool.evictConnection(c);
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
