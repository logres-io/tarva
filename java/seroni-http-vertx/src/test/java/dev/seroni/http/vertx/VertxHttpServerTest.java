package dev.seroni.http.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.server.HttpServer;
import dev.seroni.server.ServerConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class VertxHttpServerTest {

  private static Application app;
  private static HttpServer server;
  private static HttpClient client;
  private static String base;

  @BeforeAll
  static void start() {
    app = Application.configure(Env.of(Map.of("HTTP_MAX_BODY", "1kb")))
        .withRouting(r -> {
          r.get("/hello/{name}", req -> Response.text("hello " + req.param("name")));
          r.post("/echo", req -> Response.text(req.text()));
          r.get("/thread", req -> Response.text(
              "virtual=" + Thread.currentThread().isVirtual()));
          r.get("/slow", req -> {
            Thread.sleep(200);
            return Response.text("done");
          });
          r.get("/large-json", req -> {
            List<Map<String, Object>> items = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
              items.add(Map.of("id", i + 1, "title", "Row " + i, "body", "x".repeat(120)));
            }
            return Response.json(Map.of("items", items));
          });
        })
        .withServer(VertxHttpServer.factory())
        .build();
    server = app.serve(new ServerConfig(
        "127.0.0.1", 0, 1024, Duration.ofSeconds(30), Duration.ofSeconds(2)));
    client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    base = "http://127.0.0.1:" + server.port();
  }

  @AfterAll
  static void stop() {
    server.close();
    app.close();
  }

  private static HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
    return client.send(b.timeout(Duration.ofSeconds(10)).build(), BodyHandlers.ofString());
  }

  @Test
  void servesARequestEndToEnd() throws Exception {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/hello/ada")));

    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.body()).isEqualTo("hello ada");
    assertThat(r.headers().firstValue("Content-Type")).hasValue("text/plain; charset=utf-8");
    assertThat(r.headers().firstValue("X-Request-Id")).isPresent();
  }

  @Test
  void handlersRunOnVirtualThreads() throws Exception {
    assertThat(send(HttpRequest.newBuilder(URI.create(base + "/thread"))).body())
        .isEqualTo("virtual=true");
  }

  @Test
  void readsTheBody() throws Exception {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/echo"))
        .POST(BodyPublishers.ofString("ping")));

    assertThat(r.body()).isEqualTo("ping");
  }

  @Test
  void refusesBodiesOverTheLimit() throws Exception {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/echo"))
        .POST(BodyPublishers.ofString("x".repeat(2048))));

    assertThat(r.statusCode()).isEqualTo(413);
    assertThat(r.body()).isEqualTo("{\"message\":\"Payload Too Large\"}");
  }

  @Test
  void answersHeadWithoutABody() throws Exception {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/hello/ada"))
        .method("HEAD", BodyPublishers.noBody()));

    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.headers().firstValue("Content-Length")).hasValue("9");
    assertThat(r.body()).isEmpty();
  }

  @Test
  void rendersNotFoundAsJsonForJsonClients() throws Exception {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/nope"))
        .header("Accept", "application/json"));

    assertThat(r.statusCode()).isEqualTo(404);
    assertThat(r.body()).isEqualTo("{\"message\":\"Not Found\"}");
  }

  @Test
  void slowRequestsOverlap() throws Exception {
    long started = System.nanoTime();
    List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
    for (int i = 0; i < 50; i++) {
      calls.add(client.sendAsync(
          HttpRequest.newBuilder(URI.create(base + "/slow")).build(), BodyHandlers.ofString()));
    }
    for (CompletableFuture<HttpResponse<String>> c : calls) {
      assertThat(c.get().body()).isEqualTo("done");
    }
    long millis = (System.nanoTime() - started) / 1_000_000;
    assertThat(millis).as("50 requests of 200 ms each on one event loop").isLessThan(3_000);
  }

  @Test
  void writesMultiChunkZeroCopyJsonWithExactContentLength() throws Exception {
    HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/large-json")));

    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.headers().firstValue("Content-Type")).hasValue("application/json");
    assertThat(r.headers().firstValue("Content-Length"))
        .hasValue(Integer.toString(r.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length));
    assertThat(r.body()).startsWith("{\"items\":[").contains("\"title\":\"Row 39\"").endsWith("]}");
  }
}
