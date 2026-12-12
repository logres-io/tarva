package io.belac.larajava.server;

/// Starts an HTTP server. Each adapter module provides one, such as `VertxHttpServer.factory()`.
@FunctionalInterface
public interface HttpServerFactory {

  HttpServer start(RequestDispatcher dispatcher, ServerConfig config);
}
