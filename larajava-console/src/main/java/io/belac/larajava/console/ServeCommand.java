package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import io.belac.larajava.server.HttpServer;
import io.belac.larajava.server.ServerConfig;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/// Starts the HTTP server and keeps running until the process is stopped.
@Command(name = "serve", description = "Serve the application over HTTP.")
final class ServeCommand implements Callable<Integer> {

  private final Application app;

  @Option(names = "--host", description = "Host to bind (default: HTTP_HOST or 127.0.0.1).")
  @Nullable String host;

  @Option(names = "--port", description = "Port to bind (default: HTTP_PORT or 8000).")
  @Nullable Integer port;

  ServeCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() throws InterruptedException {
    ServerConfig config = ServerConfig.from(app.config());
    if (host != null) {
      config = config.withHost(host);
    }
    if (port != null) {
      config = config.withPort(port);
    }
    HttpServer server = app.serve(config);
    CountDownLatch stopped = new CountDownLatch(1);
    Runtime.getRuntime()
        .addShutdownHook(
            Thread.ofPlatform()
                .name("shutdown")
                .unstarted(
                    () -> {
                      server.close();
                      app.close();
                      stopped.countDown();
                    }));
    System.out.println(
        "Server running on http://" + config.host() + ":" + server.port() + "  (Ctrl+C to stop)");
    stopped.await();
    return 0;
  }
}
