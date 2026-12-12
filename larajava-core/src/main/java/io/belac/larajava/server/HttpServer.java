package io.belac.larajava.server;

/// A running HTTP server.
public interface HttpServer extends AutoCloseable {

  /// The bound port; useful when the configured port is 0.
  int port();

  /// Stops taking requests, lets the ones in flight finish within the shutdown grace, then stops.
  @Override
  void close();
}
