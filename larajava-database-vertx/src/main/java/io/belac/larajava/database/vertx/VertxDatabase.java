package io.belac.larajava.database.vertx;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.DatabaseConfig;
import io.belac.larajava.foundation.BootContext;
import io.vertx.core.Vertx;
import java.time.InstantSource;
import java.util.function.Function;

/// Boots or opens a Larajava [Database] backed by the non-blocking Vert.x 5 SQL client
/// (PostgreSQL, MySQL, and MariaDB) instead of JDBC/HikariCP:
///
/// ```java
/// Application.configure(env)
///     .withServices(Database.KEY, VertxDatabase::boot)
/// ```
///
/// Every `DB`, `Query`, `Schema`, `Migrator`, and `Models` call stays identical and blocking on
/// virtual threads; reactive machinery stays completely hidden behind `SqlExecutor`.
public final class VertxDatabase {

  private VertxDatabase() {}

  /// Service factory reading [DatabaseConfig] from the application's config and owning a minimal
  /// 1-event-loop [Vertx] instance closed on shutdown.
  public static Database boot(BootContext ctx) {
    Database db = open(DatabaseConfig.from(ctx.config()), ctx.threads(), ctx.clock());
    ctx.onClose(db::close);
    return db;
  }

  /// Service factory sharing a caller-managed [Vertx] instance (the instance is not closed when
  /// the database closes).
  public static Function<BootContext, Database> boot(Vertx sharedVertx) {
    return ctx -> {
      Database db = open(DatabaseConfig.from(ctx.config()), sharedVertx, ctx.clock());
      ctx.onClose(db::close);
      return db;
    };
  }

  /// Opens a Vert.x-backed [Database] with a minimal dedicated 1-event-loop [Vertx] instance.
  public static Database open(DatabaseConfig config, Threads threads, InstantSource clock) {
    return Database.open(VertxSqlExecutor.open(config, null), config.url().dialect(), clock);
  }

  /// Opens a Vert.x-backed [Database] sharing a caller-managed [Vertx] instance.
  public static Database open(DatabaseConfig config, Vertx sharedVertx, InstantSource clock) {
    return Database.open(VertxSqlExecutor.open(config, sharedVertx), config.url().dialect(), clock);
  }
}
