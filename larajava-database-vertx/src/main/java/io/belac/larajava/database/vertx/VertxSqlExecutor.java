package io.belac.larajava.database.vertx;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.DatabaseConfig;
import io.belac.larajava.database.DatabaseFailure;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.ExecResult;
import io.belac.larajava.database.QueryException;
import io.belac.larajava.database.QueryLog;
import io.belac.larajava.database.RowSink;
import io.belac.larajava.database.SqlExecutor;
import io.belac.larajava.database.SqlSession;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.file.FileSystemOptions;
import io.vertx.mysqlclient.MySQLBuilder;
import io.vertx.pgclient.PgBuilder;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.PoolOptions;
import io.vertx.sqlclient.SqlConnection;
import io.vertx.sqlclient.Transaction;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Non-blocking Vert.x 5 [SqlExecutor] for PostgreSQL, MySQL, and MariaDB.
///
/// Runs all wire I/O on a single Netty event loop (or a caller-supplied [Vertx] instance) while
/// calling virtual threads park on each statement's `Future`. Prepared statements are cached
/// per connection. Each statement outside a transaction leases a connection from the pool, so
/// statements run on as many PostgreSQL backends as the pool has connections.
final class VertxSqlExecutor implements SqlExecutor {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  static {
    if (System.getProperty("vertx.logger-delegate-factory-class-name") == null) {
      System.setProperty(
          "vertx.logger-delegate-factory-class-name",
          "io.vertx.core.logging.SLF4JLogDelegateFactory");
    }
  }

  private final Vertx vertx;
  private final boolean ownsVertx;
  private final Pool pool;
  private final VertxSqlOps ops;
  private final AtomicBoolean closed = new AtomicBoolean();

  private VertxSqlExecutor(Vertx vertx, boolean ownsVertx, Pool pool, Dialect dialect) {
    this.vertx = vertx;
    this.ownsVertx = ownsVertx;
    this.pool = pool;
    this.ops = new VertxSqlOps(dialect);
  }

  /// `transport` is the `IO_TRANSPORT` name for the Vert.x instance made here; a shared
  /// instance keeps its own.
  static VertxSqlExecutor open(
      DatabaseConfig config, @Nullable Vertx sharedVertx, String transport) {
    Dialect dialect = config.url().dialect();
    VertxConnectOptions.requireSupportedDialect(dialect);
    boolean ownsVertx = sharedVertx == null;
    Vertx vertx = sharedVertx != null ? sharedVertx : createMinimalVertx(transport);
    try {
      PoolOptions poolOpts = VertxConnectOptions.pool(config);
      Pool pool = switch (dialect) {
        case POSTGRES -> PgBuilder.pool()
            .with(poolOpts)
            .connectingTo(VertxConnectOptions.postgres(config))
            .using(vertx)
            .build();
        case MYSQL, MARIADB -> MySQLBuilder.pool()
            .with(poolOpts)
            .connectingTo(VertxConnectOptions.mysql(config))
            .using(vertx)
            .build();
        case SQLITE -> throw new IllegalStateException("SQLite is not supported by VertxSqlExecutor");
      };
      return new VertxSqlExecutor(vertx, ownsVertx, pool, dialect);
    } catch (RuntimeException e) {
      if (ownsVertx) {
        closeQuietly(vertx);
      }
      throw e;
    }
  }

  private static Vertx createMinimalVertx(String transport) {
    return IoTransport.vertx(
        new VertxOptions()
            .setEventLoopPoolSize(1)
            .setWorkerPoolSize(1)
            .setInternalBlockingPoolSize(1)
            .setFileSystemOptions(
                new FileSystemOptions()
                    .setFileCachingEnabled(false)
                    .setClassPathResolvingEnabled(false)),
        transport);
  }

  private void ensureOpen(String sql) {
    if (closed.get()) {
      throw new QueryException(sql, DatabaseFailure.CONNECTION_FAILURE, null);
    }
  }

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {
    ensureOpen(sql);
    ops.query(pool, sql, args, sink);
  }

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    ensureOpen(sql);
    return ops.update(pool, sql, args);
  }

  @Override
  public void script(String sql) {
    ensureOpen(sql);
    ops.script(pool, sql);
  }

  @Override
  public SqlSession begin() {
    ensureOpen("begin");
    long started = QueryLog.started();
    SqlConnection conn = ops.await("begin", pool.getConnection());
    try {
      Transaction tx = ops.await("begin", conn.begin());
      ops.ran("begin", started);
      return new VertxSqlSession(ops, conn, tx);
    } catch (RuntimeException e) {
      try {
        ops.await("close", conn.close());
      } catch (RuntimeException closeFailure) {
        e.addSuppressed(closeFailure);
      }
      throw e;
    }
  }

  @Override
  public boolean isClosed() {
    return closed.get();
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    try {
      pool.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (Exception e) {
      LOG.atWarn().setMessage("closing Vert.x SQL pool failed").setCause(e).log();
    }
    if (ownsVertx) {
      closeQuietly(vertx);
    }
  }

  private static void closeQuietly(Vertx vertx) {
    try {
      vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (Exception e) {
      LOG.atWarn().setMessage("closing Vert.x instance failed").setCause(e).log();
    }
  }
}
