package io.belac.larajava.database.vertx;

import io.belac.larajava.config.ConfigException;
import io.belac.larajava.database.DatabaseConfig;
import io.belac.larajava.database.DatabaseUrl;
import io.belac.larajava.database.Dialect;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.SslMode;
import io.vertx.sqlclient.PoolOptions;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/// Translates Larajava's [DatabaseConfig] into Vert.x [PgConnectOptions], [MySQLConnectOptions],
/// and [PoolOptions].
final class VertxConnectOptions {

  /// How many statements one connection may have in flight. It applies only to statements
  /// sent on the same connection, which here means inside a transaction: the pool leases a
  /// connection for each statement outside one and never pipelines across them, so this is
  /// not what decides throughput. Measured on four CPUs at 1, 16 and 256 with no difference;
  /// Vert.x's pooled client, which does pipeline across statements, put the whole load on one
  /// PostgreSQL backend (`docs/performance.md`).
  static final int DEFAULT_PG_PIPELINING_LIMIT = 256;

  private VertxConnectOptions() {}

  static PgConnectOptions postgres(DatabaseConfig config) {
    DatabaseUrl url = config.url();
    URI uri = parseJdbcUri(url);
    PgConnectOptions opts = new PgConnectOptions()
        .setHost(uri.getHost())
        .setPort(uri.getPort() > 0 ? uri.getPort() : 5432)
        .setDatabase(databaseName(uri))
        .setPipeliningLimit(DEFAULT_PG_PIPELINING_LIMIT);
    if (url.username() != null) {
      opts.setUser(url.username());
    }
    if (url.password() != null) {
      opts.setPassword(url.password());
    }
    if (config.statementCacheSize() > 0) {
      opts.setCachePreparedStatements(true);
      opts.setPreparedStatementCacheMaxSize(config.statementCacheSize());
    } else {
      opts.setCachePreparedStatements(false);
    }
    Map<String, String> query = parseQuery(uri.getRawQuery());
    String sslMode = query.get("sslmode");
    if (sslMode != null) {
      opts.setSslMode(parsePgSslMode(sslMode));
    }
    return opts;
  }

  static MySQLConnectOptions mysql(DatabaseConfig config) {
    DatabaseUrl url = config.url();
    URI uri = parseJdbcUri(url);
    MySQLConnectOptions opts = new MySQLConnectOptions()
        .setHost(uri.getHost())
        .setPort(uri.getPort() > 0 ? uri.getPort() : 3306)
        .setDatabase(databaseName(uri));
    if (url.username() != null) {
      opts.setUser(url.username());
    }
    if (url.password() != null) {
      opts.setPassword(url.password());
    }
    if (config.statementCacheSize() > 0) {
      opts.setCachePreparedStatements(true);
      opts.setPreparedStatementCacheMaxSize(config.statementCacheSize());
    } else {
      opts.setCachePreparedStatements(false);
    }
    return opts;
  }

  static PoolOptions pool(DatabaseConfig config) {
    return new PoolOptions()
        .setMaxSize(config.maxConnections())
        .setConnectionTimeout((int) Math.min(Integer.MAX_VALUE, config.connectionTimeout().toMillis()))
        .setConnectionTimeoutUnit(TimeUnit.MILLISECONDS)
        .setIdleTimeout((int) Math.min(Integer.MAX_VALUE, config.idleTimeout().toMillis()))
        .setIdleTimeoutUnit(TimeUnit.MILLISECONDS);
  }

  static void requireSupportedDialect(Dialect dialect) {
    if (dialect == Dialect.SQLITE) {
      throw new ConfigException(
          "VertxDatabase supports PostgreSQL, MySQL, and MariaDB; use Database (JDBC) for SQLite");
    }
  }

  private static URI parseJdbcUri(DatabaseUrl url) {
    String jdbc = url.jdbcUrl();
    if (!jdbc.startsWith("jdbc:")) {
      throw new ConfigException("DATABASE_URL could not be parsed for Vert.x SQL client");
    }
    URI uri = URI.create(jdbc.substring("jdbc:".length()));
    if (uri.getHost() == null || uri.getHost().isEmpty()) {
      throw new ConfigException("DATABASE_URL must name a host");
    }
    return uri;
  }

  private static String databaseName(URI uri) {
    String path = uri.getPath();
    if (path == null || path.isEmpty() || path.equals("/")) {
      return "";
    }
    return path.startsWith("/") ? path.substring(1) : path;
  }

  private static Map<String, String> parseQuery(@org.jspecify.annotations.Nullable String rawQuery) {
    if (rawQuery == null || rawQuery.isEmpty()) {
      return Map.of();
    }
    Map<String, String> out = new LinkedHashMap<>();
    for (String pair : rawQuery.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String key = eq < 0 ? pair : pair.substring(0, eq);
      String val = eq < 0 ? "" : pair.substring(eq + 1);
      out.put(
          URLDecoder.decode(key, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT),
          URLDecoder.decode(val, StandardCharsets.UTF_8));
    }
    return out;
  }

  private static SslMode parsePgSslMode(String value) {
    return switch (value.toLowerCase(Locale.ROOT)) {
      case "disable" -> SslMode.DISABLE;
      case "allow" -> SslMode.ALLOW;
      case "prefer" -> SslMode.PREFER;
      case "require" -> SslMode.REQUIRE;
      case "verify-ca" -> SslMode.VERIFY_CA;
      case "verify-full" -> SslMode.VERIFY_FULL;
      default -> throw new ConfigException("Unknown PostgreSQL sslmode: " + value);
    };
  }
}
