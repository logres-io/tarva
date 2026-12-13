package io.belac.larajava.http.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.http.SseEvent;
import io.belac.larajava.server.HttpServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class VertxStreamingTest {

  @Test
  void streamsFilesChunksAndSseOverLiveVertxServer(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("hello.txt");
    Files.writeString(file, "hello from disk");

    try (Application app = Application.configure(Env.of(Map.of(
            "HTTP_HOST", "127.0.0.1",
            "HTTP_PORT", "0")))
        .withServer(VertxHttpServer.factory())
        .withRouting(router -> {
          router.get("/file", req -> Response.file(file));
          router.get("/stream", req -> Response.stream("text/plain", out -> {
            out.write("alpha-".getBytes(StandardCharsets.UTF_8));
            out.write("beta".getBytes(StandardCharsets.UTF_8));
          }));
          router.get("/sse", req -> Response.streamEvents(sse -> {
            sse.send(SseEvent.of("ping", "1"));
            sse.send(SseEvent.of("ping", "2"));
          }));
        })
        .build();
        HttpServer server = app.serve(io.belac.larajava.server.ServerConfig.from(app.config()));
        HttpClient client = HttpClient.newHttpClient()) {
      String base = "http://127.0.0.1:" + server.port();

      HttpResponse<String> fileResp = client.send(
          HttpRequest.newBuilder(URI.create(base + "/file")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertThat(fileResp.statusCode()).isEqualTo(200);
      assertThat(fileResp.body()).isEqualTo("hello from disk");

      HttpResponse<String> streamResp = client.send(
          HttpRequest.newBuilder(URI.create(base + "/stream")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertThat(streamResp.statusCode()).isEqualTo(200);
      assertThat(streamResp.body()).isEqualTo("alpha-beta");

      HttpResponse<String> sseResp = client.send(
          HttpRequest.newBuilder(URI.create(base + "/sse")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertThat(sseResp.statusCode()).isEqualTo(200);
      assertThat(sseResp.headers().firstValue("Content-Type").orElse(""))
          .startsWith("text/event-stream");
      assertThat(sseResp.body())
          .contains("event: ping\ndata: 1\n\n")
          .contains("event: ping\ndata: 2\n\n");
    }
  }
}
