package io.belac.larajava.server;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import java.time.Duration;

/// Server settings.
///
/// | Setting | Variable | Default |
/// |---|---|---|
/// | host | `HTTP_HOST` | `127.0.0.1` |
/// | port | `HTTP_PORT` | `8000` |
/// | largest request body | `HTTP_MAX_BODY` | `2mb` |
/// | idle connection timeout | `HTTP_IDLE_TIMEOUT` | `60s` |
/// | shutdown grace | `HTTP_SHUTDOWN_GRACE` | `10s` |
@ValueBased
public record ServerConfig(
    String host, int port, long maxBodyBytes, Duration idleTimeout, Duration shutdownGrace) {

  public ServerConfig {
    if (port < 0 || port > 65535) {
      throw new IllegalArgumentException("a port is 0-65535, not " + port);
    }
    if (maxBodyBytes < 0 || maxBodyBytes > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("the body limit must fit in memory: " + maxBodyBytes);
    }
  }

  public static ServerConfig from(Config config) {
    return new ServerConfig(
        config.string("http.host", "127.0.0.1"),
        config.integer("http.port", 8000),
        config.bytes("http.max-body", 2L * 1024 * 1024),
        config.duration("http.idle-timeout", Duration.ofSeconds(60)),
        config.duration("http.shutdown-grace", Duration.ofSeconds(10)));
  }

  public ServerConfig withHost(String newHost) {
    return new ServerConfig(newHost, port, maxBodyBytes, idleTimeout, shutdownGrace);
  }

  public ServerConfig withPort(int newPort) {
    return new ServerConfig(host, newPort, maxBodyBytes, idleTimeout, shutdownGrace);
  }
}
