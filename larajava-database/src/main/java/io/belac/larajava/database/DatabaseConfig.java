package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import java.time.Duration;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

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
/// | timePrecision | `DB_TIME_PRECISION` | `micros` (`seconds`, `millis`, or `micros`) |
/// | readUrl | `DB_READ_URL` | optional read-replica URL |
/// | sticky | `DB_STICKY` | `true` (route reads to primary after a write in the same scope) |
@ValueBased
public record DatabaseConfig(
    DatabaseUrl url,
    int maxConnections,
    int minIdle,
    Duration connectionTimeout,
    Duration idleTimeout,
    int statementCacheSize,
    TimePrecision timePrecision,
    @Nullable DatabaseUrl readUrl,
    boolean sticky) {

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
    this(
        url,
        maxConnections,
        minIdle,
        connectionTimeout,
        idleTimeout,
        StatementCache.DEFAULT_CAPACITY,
        TimePrecision.MICROS,
        null,
        true);
  }

  public DatabaseConfig(
      DatabaseUrl url,
      int maxConnections,
      int minIdle,
      Duration connectionTimeout,
      Duration idleTimeout,
      int statementCacheSize) {
    this(
        url,
        maxConnections,
        minIdle,
        connectionTimeout,
        idleTimeout,
        statementCacheSize,
        TimePrecision.MICROS,
        null,
        true);
  }

  public DatabaseConfig(
      DatabaseUrl url,
      int maxConnections,
      int minIdle,
      Duration connectionTimeout,
      Duration idleTimeout,
      int statementCacheSize,
      TimePrecision timePrecision) {
    this(
        url,
        maxConnections,
        minIdle,
        connectionTimeout,
        idleTimeout,
        statementCacheSize,
        timePrecision,
        null,
        true);
  }

  public static DatabaseConfig from(Config config) {
    String precision = config.string("db.time-precision", "micros");
    String rawRead = config.string("db.read-url", "");
    DatabaseUrl read = rawRead.isBlank() ? null : DatabaseUrl.parse(rawRead);
    return new DatabaseConfig(
        DatabaseUrl.parse(config.require("database.url")),
        config.integer("db.max-connections", 10),
        config.integer("db.min-idle", 0),
        config.duration("db.connection-timeout", Duration.ofSeconds(10)),
        config.duration("db.idle-timeout", Duration.ofSeconds(60)),
        config.integer("db.statement-cache-size", StatementCache.DEFAULT_CAPACITY),
        TimePrecision.parse(precision),
        read,
        config.bool("db.sticky", true));
  }

  /// Reads a named connection configuration from `DB_<NAME>_URL` (and optional `DB_<NAME>_*`
  /// overrides falling back to the global `DB_*` defaults).
  public static DatabaseConfig forConnection(Config config, String name) {
    String slug = name.toLowerCase(Locale.ROOT).replace('_', '-');
    String prefix = "db." + slug + ".";
    String url = config.require(prefix + "url");
    String rawRead = config.string(prefix + "read-url", "");
    DatabaseUrl read = rawRead.isBlank() ? null : DatabaseUrl.parse(rawRead);
    String precision = config.string(prefix + "time-precision", config.string("db.time-precision", "micros"));
    return new DatabaseConfig(
        DatabaseUrl.parse(url),
        config.integer(prefix + "max-connections", config.integer("db.max-connections", 10)),
        config.integer(prefix + "min-idle", config.integer("db.min-idle", 0)),
        config.duration(prefix + "connection-timeout", config.duration("db.connection-timeout", Duration.ofSeconds(10))),
        config.duration(prefix + "idle-timeout", config.duration("db.idle-timeout", Duration.ofSeconds(60))),
        config.integer(prefix + "statement-cache-size", config.integer("db.statement-cache-size", StatementCache.DEFAULT_CAPACITY)),
        TimePrecision.parse(precision),
        read,
        config.bool(prefix + "sticky", config.bool("db.sticky", true)));
  }

  /// Returns a copy targeting [#readUrl()] (with `readUrl` cleared) for opening the read pool.
  public DatabaseConfig forReadReplica() {
    if (readUrl == null) {
      throw new IllegalStateException("readUrl is not configured");
    }
    return new DatabaseConfig(
        readUrl,
        maxConnections,
        minIdle,
        connectionTimeout,
        idleTimeout,
        statementCacheSize,
        timePrecision,
        null,
        sticky);
  }

  /// Returns a copy with a read replica configured.
  public DatabaseConfig withReadReplica(String replicaUrl, boolean stickyReads) {
    return new DatabaseConfig(
        url,
        maxConnections,
        minIdle,
        connectionTimeout,
        idleTimeout,
        statementCacheSize,
        timePrecision,
        DatabaseUrl.parse(replicaUrl),
        stickyReads);
  }

  /// The defaults with a given URL.
  public static DatabaseConfig of(String url) {
    return new DatabaseConfig(
        DatabaseUrl.parse(url),
        10,
        0,
        Duration.ofSeconds(10),
        Duration.ofSeconds(60),
        StatementCache.DEFAULT_CAPACITY,
        TimePrecision.MICROS,
        null,
        true);
  }
}
