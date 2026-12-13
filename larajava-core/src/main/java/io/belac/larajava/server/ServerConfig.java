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
/// | event loops | `HTTP_EVENT_LOOPS` | `2` with four or more cores, otherwise `1` |
/// | socket transport | `IO_TRANSPORT`: `nio`, `epoll` or `io_uring` | `nio` |
///
/// `IO_TRANSPORT` is also read by the Vert.x SQL backend. `epoll` and `io_uring` are Linux
/// only and need Netty's native library on the class path; without it the server says so and
/// uses `nio` (`docs/performance.md` has what each is worth).
///
/// An event loop does socket I/O and HTTP framing; requests run on virtual threads, which use
/// every core. One loop is the limit only for small responses at a high rate, where a second
/// raised throughput by half or more on four cores; a third and fourth added nothing, and
/// routes that query a database were the same with one or two (`docs/performance.md`).
@ValueBased
public record ServerConfig(
    String host,
    int port,
    long maxBodyBytes,
    Duration idleTimeout,
    Duration shutdownGrace,
    int eventLoops,
    String transport) {

  public ServerConfig {
    if (!transport.equals("nio") && !transport.equals("epoll") && !transport.equals("io_uring")) {
      throw new IllegalArgumentException(
          "IO_TRANSPORT must be nio, epoll or io_uring, not " + transport);
    }
    if (eventLoops < 1 || eventLoops > 64) {
      throw new IllegalArgumentException("HTTP_EVENT_LOOPS must be 1-64, not " + eventLoops);
    }
    if (port < 0 || port > 65535) {
      throw new IllegalArgumentException("a port is 0-65535, not " + port);
    }
    if (maxBodyBytes < 0 || maxBodyBytes > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("the body limit must fit in memory: " + maxBodyBytes);
    }
  }

  /// With one event loop, on the JDK's own transport.
  public ServerConfig(
      String host, int port, long maxBodyBytes, Duration idleTimeout, Duration shutdownGrace) {
    this(host, port, maxBodyBytes, idleTimeout, shutdownGrace, 1, "nio");
  }

  public static ServerConfig from(Config config) {
    return new ServerConfig(
        config.string("http.host", "127.0.0.1"),
        config.integer("http.port", 8000),
        config.bytes("http.max-body", 2L * 1024 * 1024),
        config.duration("http.idle-timeout", Duration.ofSeconds(60)),
        config.duration("http.shutdown-grace", Duration.ofSeconds(10)),
        config.integer(
            "http.event-loops", defaultEventLoops(Runtime.getRuntime().availableProcessors())),
        config.string("io.transport", "nio"));
  }

  /// How many event loops a machine with this many cores gets when `HTTP_EVENT_LOOPS` is not
  /// set.
  public static int defaultEventLoops(int cores) {
    return cores >= 4 ? 2 : 1;
  }

  public ServerConfig withHost(String newHost) {
    return new ServerConfig(
        newHost, port, maxBodyBytes, idleTimeout, shutdownGrace, eventLoops, transport);
  }

  public ServerConfig withPort(int newPort) {
    return new ServerConfig(
        host, newPort, maxBodyBytes, idleTimeout, shutdownGrace, eventLoops, transport);
  }

  public ServerConfig withEventLoops(int loops) {
    return new ServerConfig(host, port, maxBodyBytes, idleTimeout, shutdownGrace, loops, transport);
  }

  public ServerConfig withTransport(String name) {
    return new ServerConfig(host, port, maxBodyBytes, idleTimeout, shutdownGrace, eventLoops, name);
  }
}
