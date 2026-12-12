package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import java.time.Duration;

/// Database settings.
///
/// | Setting | Variable | Default |
/// |---|---|---|
/// | url | `DATABASE_URL` | required |
/// | maxConnections | `DB_MAX_CONNECTIONS` | 10 |
/// | minIdle | `DB_MIN_IDLE` | 0: connections open when needed and close when idle |
/// | connectionTimeout | `DB_CONNECTION_TIMEOUT` | 10s |
/// | idleTimeout | `DB_IDLE_TIMEOUT` | 60s |
/// | statementCacheSize | `DB_STATEMENT_CACHE_SIZE` | 256 (0 disables statement caching) |
@ValueBased
public record DatabaseConfig(
    DatabaseUrl url,
    int maxConnections,
    int minIdle,
    Duration connectionTimeout,
    Duration idleTimeout,
    int statementCacheSize) {

  public DatabaseConfig {
    if (maxConnections < 1) {
      throw new IllegalArgumentException("DB_MAX_CONNECTIONS must be at least 1, not " + maxConnections);
    }
    if (minIdle < 0 || minIdle > maxConnections) {
      throw new IllegalArgumentException(
          "DB_MIN_IDLE must be 0-" + maxConnections + " (DB_MAX_CONNECTIONS), not " + minIdle);
    }
    if (connectionTimeout.isNegative() || connectionTimeout.isZero()) {
      throw new IllegalArgumentException("DB_CONNECTION_TIMEOUT must be positive");
    }
    if (idleTimeout.isNegative()) {
      throw new IllegalArgumentException("DB_IDLE_TIMEOUT must not be negative");
    }
    if (statementCacheSize < 0) {
      throw new IllegalArgumentException(
          "DB_STATEMENT_CACHE_SIZE must not be negative, not " + statementCacheSize);
    }
  }

  public DatabaseConfig(
      DatabaseUrl url,
      int maxConnections,
      int minIdle,
      Duration connectionTimeout,
      Duration idleTimeout) {
    this(url, maxConnections, minIdle, connectionTimeout, idleTimeout, StatementCache.DEFAULT_CAPACITY);
  }

  public static DatabaseConfig from(Config config) {
    return new DatabaseConfig(
        DatabaseUrl.parse(config.require("database.url")),
        config.integer("db.max-connections", 10),
        config.integer("db.min-idle", 0),
        config.duration("db.connection-timeout", Duration.ofSeconds(10)),
        config.duration("db.idle-timeout", Duration.ofSeconds(60)),
        config.integer("db.statement-cache-size", StatementCache.DEFAULT_CAPACITY));
  }

  /// The defaults with a given URL.
  public static DatabaseConfig of(String url) {
    return new DatabaseConfig(
        DatabaseUrl.parse(url),
        10,
        0,
        Duration.ofSeconds(10),
        Duration.ofSeconds(60),
        StatementCache.DEFAULT_CAPACITY);
  }
}
