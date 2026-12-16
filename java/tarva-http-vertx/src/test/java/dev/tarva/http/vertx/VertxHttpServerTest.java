package dev.tarva.http.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.Current;
import dev.tarva.http.Handler;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.server.HttpServer;
import dev.tarva.server.ServerConfig;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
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

  @Test
  void terminableMiddlewareRunsAfterHttpResponseIsSent() throws Exception {
    CountDownLatch clientReceivedResponse = new CountDownLatch(1);
    CountDownLatch terminateFinished = new CountDownLatch(1);
    AtomicReference<String> terminateInfo = new AtomicReference<>();

    Middleware terminable = new Middleware() {
      @Override
      public Response handle(Request request, Handler next) throws Exception {
        return next.handle(request);
      }

      @Override
      public void terminate(Request request, Response response) throws Exception {
        // Wait until the HTTP client has actually received the full response!
        // If terminate ran before flushing the response, this would deadlock until timeout.
        boolean receivedFirst = clientReceivedResponse.await(5, TimeUnit.SECONDS);
        terminateInfo.set(
            "afterClient=" + receivedFirst
                + " virtual=" + Thread.currentThread().isVirtual()
                + " param=" + request.param("id")
                + " status=" + response.status()
                + " reqId=" + Current.requestId());
        terminateFinished.countDown();
      }
    };

    try (Application termApp = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> m.alias("term", terminable))
        .withRouting(r -> r.get("/term/{id}", req -> Response.text("done")).middleware("term"))
        .withServer(VertxHttpServer.factory())
        .build();
        HttpServer termServer = termApp.serve(new ServerConfig(
            "127.0.0.1", 0, 1024, Duration.ofSeconds(30), Duration.ofSeconds(2)))) {
      String url = "http://127.0.0.1:" + termServer.port() + "/term/77";
      HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(url))
          .header("X-Request-Id", "vertx-term-1"));
      assertThat(r.statusCode()).isEqualTo(200);
      assertThat(r.body()).isEqualTo("done");

      // Release terminate only AFTER the client received the response!
      clientReceivedResponse.countDown();
      assertThat(terminateFinished.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(terminateInfo.get())
          .isEqualTo("afterClient=true virtual=true param=77 status=200 reqId=vertx-term-1");
    }
  }
}
