package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Connection settings for a [RedisClient], parsed from `REDIS_URL` (`redis://` or `rediss://`) or
/// `REDIS_HOST`, `REDIS_PORT`, `REDIS_USERNAME`, `REDIS_PASSWORD`, `REDIS_DB`, `REDIS_CACHE_DB`,
/// `REDIS_TIMEOUT_MS`, and `REDIS_POOL_SIZE`.
@ValueBased
public record RedisConfig(
    String host,
    int port,
    boolean tls,
    @Nullable String username,
    @Nullable String password,
    int database,
    Duration timeout,
    int poolSize) {

  public static final int DEFAULT_PORT = 6379;
  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);
  public static final int DEFAULT_POOL_SIZE = 16;

  /// Default application Redis connection (`REDIS_DB`, default `0`).
  public static RedisConfig from(Config cfg) {
    return parse(cfg, cfg.integer("redis.db", 0));
  }

  /// Cache Redis connection (`REDIS_CACHE_DB`, default `1`, so `Cache.flush()` never erases
  /// application data in DB 0 — matching Laravel).
  public static RedisConfig forCache(Config cfg) {
    return parse(cfg, cfg.integer("redis.cache_db", 1));
  }

  /// Parses a standalone `redis://` or `rediss://` URL (useful for tests and named connections).
  public static RedisConfig fromUrl(String url) {
    return parseUrl(url, 0, DEFAULT_TIMEOUT, DEFAULT_POOL_SIZE);
  }

  private static RedisConfig parse(Config cfg, int defaultDb) {
    Duration timeout = Duration.ofMillis(cfg.integer("redis.timeout_ms", (int) DEFAULT_TIMEOUT.toMillis()));
    int poolSize = Math.max(1, cfg.integer("redis.pool_size", DEFAULT_POOL_SIZE));
    String url = cfg.string("redis.url", "");
    if (!url.isEmpty()) {
      return parseUrl(url, defaultDb, timeout, poolSize);
    }
    String host = cfg.string("redis.host", "127.0.0.1");
    int port = cfg.integer("redis.port", DEFAULT_PORT);
    boolean tls = cfg.bool("redis.tls", false);
    String username = emptyToNull(cfg.string("redis.username", ""));
    String password = emptyToNull(cfg.string("redis.password", ""));
    return new RedisConfig(host, port, tls, username, password, defaultDb, timeout, poolSize);
  }

  private static RedisConfig parseUrl(
      String url, int defaultDb, Duration defaultTimeout, int defaultPoolSize) {
    URI uri = URI.create(url);
    String scheme = uri.getScheme() == null ? "redis" : uri.getScheme().toLowerCase();
    boolean tls = switch (scheme) {
      case "redis" -> false;
      case "rediss" -> true;
      default -> throw new IllegalArgumentException("unsupported redis URL scheme: " + scheme);
    };
    String host = uri.getHost() == null || uri.getHost().isEmpty() ? "127.0.0.1" : uri.getHost();
    int port = uri.getPort() > 0 ? uri.getPort() : DEFAULT_PORT;

    String username = null;
    String password = null;
    String rawUserInfo = uri.getRawUserInfo();
    if (rawUserInfo != null && !rawUserInfo.isEmpty()) {
      int colon = rawUserInfo.indexOf(':');
      if (colon < 0) {
        password = decode(rawUserInfo);
      } else {
        username = emptyToNull(decode(rawUserInfo.substring(0, colon)));
        password = emptyToNull(decode(rawUserInfo.substring(colon + 1)));
      }
    }

    int db = defaultDb;
    String path = uri.getPath();
    if (path != null && path.length() > 1) {
      String segment = path.substring(1);
      int slash = segment.indexOf('/');
      if (slash > 0) {
        segment = segment.substring(0, slash);
      }
      if (!segment.isEmpty()) {
        db = Integer.parseInt(segment);
      }
    }

    Duration timeout = defaultTimeout;
    int poolSize = defaultPoolSize;
    String query = uri.getRawQuery();
    if (query != null && !query.isEmpty()) {
      for (String pair : query.split("&")) {
        int eq = pair.indexOf('=');
        if (eq <= 0) {
          continue;
        }
        String k = decode(pair.substring(0, eq));
        String v = decode(pair.substring(eq + 1));
        if ("pool_size".equals(k)) {
          poolSize = Math.max(1, Integer.parseInt(v));
        } else if ("timeout_ms".equals(k)) {
          timeout = Duration.ofMillis(Long.parseLong(v));
        } else if ("db".equals(k)) {
          db = Integer.parseInt(v);
        }
      }
    }
    return new RedisConfig(host, port, tls, username, password, db, timeout, poolSize);
  }

  private static String decode(String raw) {
    return URLDecoder.decode(raw, StandardCharsets.UTF_8);
  }

  private static @Nullable String emptyToNull(String value) {
    return value.isEmpty() ? null : value;
  }
}
