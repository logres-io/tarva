package io.belac.larajava.http.vertx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.server.HttpServer;
import io.belac.larajava.server.ServerConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/// `HTTP_EVENT_LOOPS`: two loops on four cores or more, one below, and every loop serves the
/// same port.
class VertxEventLoopsTest {

  @Test
  void theDefaultFollowsTheNumberOfCores() {
    assertThat(ServerConfig.defaultEventLoops(1)).isEqualTo(1);
    assertThat(ServerConfig.defaultEventLoops(2)).isEqualTo(1);
    assertThat(ServerConfig.defaultEventLoops(4)).isEqualTo(2);
    assertThat(ServerConfig.defaultEventLoops(64)).isEqualTo(2);

    Application app = Application.configure(Env.of(Map.of())).build();
    try {
      assertThat(ServerConfig.from(app.config()).eventLoops())
          .isEqualTo(ServerConfig.defaultEventLoops(Runtime.getRuntime().availableProcessors()));
    } finally {
      app.close();
    }
  }

  @Test
  void theSettingIsReadAndChecked() {
    Application app = Application.configure(Env.of(Map.of("HTTP_EVENT_LOOPS", "3"))).build();
    try {
      assertThat(ServerConfig.from(app.config()).eventLoops()).isEqualTo(3);
    } finally {
      app.close();
    }
    ServerConfig one = new ServerConfig(
        "127.0.0.1", 0, 1024, Duration.ofSeconds(30), Duration.ofSeconds(2));
    assertThatThrownBy(() -> one.withEventLoops(0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("HTTP_EVENT_LOOPS");
  }

  @Test
  void twoEventLoopsServeTheSamePort() throws Exception {
    Application app = Application.configure(Env.of(Map.of()))
        .withRouting(r -> r.get("/hello", req -> Response.text("hello")))
        .withServer(VertxHttpServer.factory())
        .build();
    long before = eventLoopThreads();
    HttpServer server = app.serve(new ServerConfig(
            "127.0.0.1", 0, 1024, Duration.ofSeconds(30), Duration.ofSeconds(2))
        .withEventLoops(2));
    try {
      // A new client per request is a new connection, so both loops get some.
      for (int i = 0; i < 8; i++) {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
          var response = client.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/hello"))
                  .timeout(Duration.ofSeconds(10))
                  .build(),
              BodyHandlers.ofString());
          assertThat(response.statusCode()).isEqualTo(200);
          assertThat(response.body()).isEqualTo("hello");
        }
      }
      assertThat(eventLoopThreads() - before).isEqualTo(2);
    } finally {
      server.close();
      app.close();
    }
  }

  @Test
  void theTransportIsReadAndChecked() {
    Application app = Application.configure(Env.of(Map.of("IO_TRANSPORT", "epoll"))).build();
    try {
      assertThat(ServerConfig.from(app.config()).transport()).isEqualTo("epoll");
    } finally {
      app.close();
    }
    ServerConfig nio = new ServerConfig(
        "127.0.0.1", 0, 1024, Duration.ofSeconds(30), Duration.ofSeconds(2));
    assertThat(nio.transport()).isEqualTo("nio");
    assertThatThrownBy(() -> nio.withTransport("kqueue"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("IO_TRANSPORT");
  }

  @Test
  void aTransportThatCannotBeUsedFallsBackToNio() throws Exception {
    // No native library is on the test class path, so both names end up on NIO and still serve.
    for (String name : new String[] {"epoll", "io_uring"}) {
      Application app = Application.configure(Env.of(Map.of()))
          .withRouting(r -> r.get("/hello", req -> Response.text("hello")))
          .withServer(VertxHttpServer.factory())
          .build();
      HttpServer server = app.serve(new ServerConfig(
              "127.0.0.1", 0, 1024, Duration.ofSeconds(30), Duration.ofSeconds(2))
          .withTransport(name));
      try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
        var response = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/hello"))
                .timeout(Duration.ofSeconds(10))
                .build(),
            BodyHandlers.ofString());
        assertThat(response.body()).isEqualTo("hello");
      } finally {
        server.close();
        app.close();
      }
    }
  }

  private static long eventLoopThreads() {
    return Thread.getAllStackTraces().keySet().stream()
        .filter(thread -> thread.getName().startsWith("vert.x-eventloop-thread-"))
        .count();
  }
}
